#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Program volatile SRAM bitstream onto XCVU13P, load a binary payload to DDR4
# at 0x8000_0000 via JTAG-AXI, release DitDah-A1 from reset, and capture live
# UART output (115200 8N1). Never touches QSPI, PCIe, or board MCU.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../.." && pwd)"

FPGA_HOST="${1:-${FPGA_HOST:-}}"
PAYLOAD_BIN="${2:-${PAYLOAD_BIN:-${REPO_ROOT}/sw/stress/rva23_boot_test.bin}}"
if [[ -z "${FPGA_HOST}" ]]; then
  echo "Usage: FPGA_HOST=<ssh-host> $0 [ssh-host] [payload.bin]" >&2
  exit 2
fi
if [[ ! -f "${PAYLOAD_BIN}" ]]; then
  echo "ERROR: Payload binary not found: ${PAYLOAD_BIN}" >&2
  exit 1
fi

REMOTE_DIR="${REMOTE_DIR:-/tmp/ditdah-soc-linux-1h}"
REMOTE_BIT="${REMOTE_BIT:-${REMOTE_DIR}/out/vu13p_a1_linux_1h.bit}"
LOCAL_OUT="${LOCAL_OUT:-${REPO_ROOT}/build/a1_linux_1h}"
UART_DEV="${UART_DEV:-}"
LOAD_ADDR="${LOAD_ADDR:-0x80000000}"
CAPTURE_SECS="${CAPTURE_SECS:-4.0}"
SSH_OPTS=(-o BatchMode=yes -o ConnectTimeout=15)

mkdir -p "${LOCAL_OUT}"

echo "[boot] Staging payload $(basename "${PAYLOAD_BIN}") ($(wc -c < "${PAYLOAD_BIN}") bytes) to ${FPGA_HOST}"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" "mkdir -p '${REMOTE_DIR}/load'"
cat "${PAYLOAD_BIN}" | ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" "cat > '${REMOTE_DIR}/load/payload.bin'"

echo "[boot] Programming volatile SRAM, loading DDR4 via JTAG-AXI, releasing CPU, capturing UART"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" bash -s -- "${REMOTE_BIT}" "${REMOTE_DIR}/load/payload.bin" "${LOAD_ADDR}" "${UART_DEV}" "${CAPTURE_SECS}" <<'REMOTE_EOF' | tee "${LOCAL_OUT}/uart_capture.log"
set -euo pipefail
REMOTE_BIT="$1"
PAYLOAD_PATH="$2"
LOAD_ADDR="$3"
UART_DEV="$4"
CAPTURE_SECS="$5"

if [[ ! -f "${REMOTE_BIT}" ]]; then
  echo "ERROR: Bitstream not found: ${REMOTE_BIT}" >&2
  exit 1
fi

export XILINX_LOCAL_USER_DATA=no

# Generate Vivado hw_manager Tcl loader script from payload binary
nix shell nixpkgs#python3 -c python3 - "${REMOTE_BIT}" "${PAYLOAD_PATH}" "${LOAD_ADDR}" /tmp/ditdah_jtag_boot.tcl <<'PY_GEN'
import sys, struct

bit_path, bin_path, load_addr_s, tcl_path = sys.argv[1:5]
load_addr = int(load_addr_s, 0)
data = open(bin_path, "rb").read()
orig_len = len(data)
if len(data) % 8 != 0:
    data += b"\x00" * (8 - (len(data) % 8))
words = [struct.unpack_from("<Q", data, i)[0] for i in range(0, len(data), 8)]

lines = [
    "open_hw_manager",
    "connect_hw_server -url 127.0.0.1:3121 -allow_non_jtag",
    "open_hw_target",
    'set dev [lindex [get_hw_devices *xcvu13p*] 0]',
    'puts "=== PROGRAMMING VOLATILE SRAM: $dev ==="',
    f'set_property PROGRAM.FILE "{bit_path}" $dev',
    "program_hw_devices $dev",
    "refresh_hw_device $dev",
    'set axi [lindex [get_hw_axis] 0]',
    'if {$axi eq ""} { puts "ERROR: No hw_axi core found"; exit 1 }',
    'puts "=== FOUND HW_AXI: $axi ==="',
    "reset_hw_axi $axi",
    "",
    "# 1. Poll CTRL reg at 0x0000_0000 for magic 0xA123 and DDR4 calib_done == 1",
    "set calib_ok 0",
    "for {set i 0} {$i < 40} {incr i} {",
    "  create_hw_axi_txn -force rd_ctrl $axi -address 00000000 -len 1 -type read",
    "  run_hw_axi -quiet [get_hw_axi_txns rd_ctrl]",
    "  set val [get_property DATA [get_hw_axi_txns rd_ctrl]]",
    '  puts "CTRL_POLL($i) = 0x$val"',
    '  scan [string range $val 8 15] %x lo32',
    '  if {(($lo32 >> 16) & 0xffff) == 0xA123 && (($lo32 & 0x2) != 0)} {',
    "    set calib_ok 1",
    "    break",
    "  }",
    "  after 100",
    "}",
    'if {!$calib_ok} { puts "ERROR: DDR4 calib_done did not assert"; exit 1 }',
    'puts "=== DDR4 CALIB_DONE=1, MAGIC=0xA123 VERIFIED ==="',
    "",
    "# 2. Self-check 2-word burst ordering in scratch DDR4 @ 0x800F_0000",
    "create_hw_axi_txn -force wr_ord $axi -address 800f0000 -len 2 -type write -data {0102030405060708 1112131415161718}",
    "run_hw_axi -quiet [get_hw_axi_txns wr_ord]",
    "create_hw_axi_txn -force rd_ord0 $axi -address 800f0000 -len 1 -type read",
    "create_hw_axi_txn -force rd_ord1 $axi -address 800f0008 -len 1 -type read",
    "run_hw_axi -quiet [get_hw_axi_txns {rd_ord0 rd_ord1}]",
    'set v0 [get_property DATA [get_hw_axi_txns rd_ord0]]',
    'set v1 [get_property DATA [get_hw_axi_txns rd_ord1]]',
    'puts "BURST_ORDER_CHECK: @0=$v0 @8=$v1"',
    'set reverse_burst [expr {[string tolower $v0] eq "1112131415161718" ? 1 : 0}]',
    'puts "BURST_REVERSE=$reverse_burst"',
    "",
    f'puts "=== UPLOADING {orig_len} BYTES ({len(words)} x 64b words) TO 0x{load_addr:08x} ==="',
    "set t0 [clock milliseconds]",
]

# Emit burst writes (up to 256 words = 2048 bytes per burst, respecting 4 KiB boundary)
idx = 0
chunk_id = 0
while idx < len(words):
    addr = load_addr + idx * 8
    page_rem = (4096 - (addr & 0xfff)) // 8
    n = min(256, page_rem, len(words) - idx)
    chunk_fwd = " ".join(f"{w:016x}" for w in words[idx:idx+n])
    chunk_rev = " ".join(f"{w:016x}" for w in reversed(words[idx:idx+n]))
    lines.append(f'set d_{chunk_id} [expr {{$reverse_burst ? {{{chunk_rev}}} : {{{chunk_fwd}}}}}]')
    lines.append(f'create_hw_axi_txn -force wr_pay $axi -address {addr:08x} -len {n} -type write -data $d_{chunk_id}')
    lines.append("run_hw_axi -quiet [get_hw_axi_txns wr_pay]")
    idx += n
    chunk_id += 1

exp0 = f"{words[0]:016x}"
exp1 = f"{words[1]:016x}" if len(words) > 1 else "0000000000000000"
lines += [
    "set t1 [clock milliseconds]",
    "set dt_ms [expr {max(1, $t1 - $t0)}]",
    f"set kbps [expr {{({len(words)*8}.0 / 1024.0) / ($dt_ms / 1000.0)}}]",
    f'puts [format "=== JTAG_AXI_UPLOAD: %d bytes in %d ms (%.1f KiB/s) ===" {len(words)*8} $dt_ms $kbps]',
    "",
    "# 3. Readback verify first 2 words at load address",
    f"create_hw_axi_txn -force rd_v0 $axi -address {load_addr:08x} -len 1 -type read",
    f"create_hw_axi_txn -force rd_v1 $axi -address {load_addr+8:08x} -len 1 -type read",
    "run_hw_axi -quiet [get_hw_axi_txns {rd_v0 rd_v1}]",
    'set rv0 [string tolower [get_property DATA [get_hw_axi_txns rd_v0]]]',
    'set rv1 [string tolower [get_property DATA [get_hw_axi_txns rd_v1]]]',
    f'puts "READBACK: @0=0x$rv0 (exp 0x{exp0}) @8=0x$rv1 (exp 0x{exp1})"',
    f'if {{$rv0 ne "{exp0}" || $rv1 ne "{exp1}"}} {{ puts "ERROR: DDR4 readback mismatch!"; exit 1 }}',
    "",
    "# 4. Release DitDah-A1 CPU reset (write 1 to CTRL 0x0000_0000)",
    "create_hw_axi_txn -force wr_rel $axi -address 00000000 -len 1 -type write -data 0000000000000001",
    "run_hw_axi -quiet [get_hw_axi_txns wr_rel]",
    "after 150",
    "create_hw_axi_txn -force rd_post $axi -address 00000000 -len 1 -type read",
    "run_hw_axi -quiet [get_hw_axi_txns rd_post]",
    'puts "POST_RELEASE_CTRL = 0x[get_property DATA [get_hw_axi_txns rd_post]]"',
    "close_hw_target",
    "disconnect_hw_server",
    "close_hw_manager",
    "exit 0",
]
open(tcl_path, "w").write("\n".join(lines) + "\n")
PY_GEN

hw_server -s TCP:127.0.0.1:3121 >/tmp/ditdah_hw_server.log 2>&1 &
HWPID=$!
cleanup() {
  kill "${HWPID}" 2>/dev/null || true
  pkill -f "[h]w_server -s TCP:127.0.0.1:3121" 2>/dev/null || true
  wait "${HWPID}" 2>/dev/null || true
  rm -f /tmp/ditdah_hw_server.log /tmp/ditdah_jtag_boot.tcl
}
trap cleanup EXIT

sleep 2
vivado -mode batch -nojournal -nolog -source /tmp/ditdah_jtag_boot.tcl

kill "${HWPID}" 2>/dev/null || true
pkill -f "[h]w_server -s TCP:127.0.0.1:3121" 2>/dev/null || true
wait "${HWPID}" 2>/dev/null || true
sleep 1

if [[ -z "${UART_DEV}" ]]; then
  UART_DEV="$(ls /dev/serial/by-id/*XCVU13P*-if01-port0 2>/dev/null | head -n 1 || true)"
fi
if [[ -z "${UART_DEV}" || ! -e "${UART_DEV}" ]]; then
  echo "ERROR: FPGA UART by-id device not found" >&2
  ls -la /dev/serial/by-id/ >&2 || true
  exit 1
fi

echo "=== LIVE UART CAPTURE (${UART_DEV}, 115200 8N1, ${CAPTURE_SECS}s) ==="
nix shell nixpkgs#python3 -c python3 - "${UART_DEV}" "${CAPTURE_SECS}" <<'PY_UART'
import os, sys, time, select, termios

dev = sys.argv[1]
secs = float(sys.argv[2])
fd = os.open(dev, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
try:
    attrs = termios.tcgetattr(fd)
    attrs[0] = 0
    attrs[1] = 0
    attrs[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
    attrs[3] = 0
    attrs[4] = termios.B115200
    attrs[5] = termios.B115200
    termios.tcsetattr(fd, termios.TCSANOW, attrs)
    termios.tcflush(fd, termios.TCIOFLUSH)

    buf = bytearray()
    end = time.monotonic() + secs
    while time.monotonic() < end:
        r, _, _ = select.select([fd], [], [], max(0.05, end - time.monotonic()))
        if r:
            try:
                chunk = os.read(fd, 4096)
                if chunk:
                    buf.extend(chunk)
            except BlockingIOError:
                pass
    text = buf.decode("ascii", errors="replace")
    print(text, end="")
    if not text.endswith("\n"):
        print()
    ok = "DITDAH-A1 RVA23S64 DDR4 BOOT OK" in text
    print(f"=== VERIFY_LIVE_BOOT: {ok} ({len(buf)} bytes captured) ===")
    if not ok:
        sys.exit(1)
finally:
    os.close(fd)
PY_UART
REMOTE_EOF
