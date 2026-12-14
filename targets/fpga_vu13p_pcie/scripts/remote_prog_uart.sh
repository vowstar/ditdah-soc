#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Program volatile FPGA SRAM over JTAG (never QSPI) and capture live UART
# banners plus RX echo proof from the target board.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../.." && pwd)"

FPGA_HOST="${1:-${FPGA_HOST:-}}"
if [[ -z "${FPGA_HOST}" ]]; then
  echo "Usage: FPGA_HOST=<ssh-host> $0 [ssh-host]" >&2
  exit 2
fi

REMOTE_DIR="${REMOTE_DIR:-/tmp/ditdah-soc-build}"
REMOTE_BIT="${REMOTE_BIT:-${REMOTE_DIR}/out/vu13p_smoke.bit}"
LOCAL_OUT="${LOCAL_OUT:-${REPO_ROOT}/build/smoke}"
UART_DEV="${UART_DEV:-}"
SSH_OPTS=(-o BatchMode=yes -o ConnectTimeout=15)

mkdir -p "${LOCAL_OUT}"

echo "[prog] Programming volatile SRAM on ${FPGA_HOST} (${REMOTE_BIT})"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" bash -s -- "${REMOTE_BIT}" "${UART_DEV}" <<'REMOTE_EOF' | tee "${LOCAL_OUT}/uart_capture.log"
set -euo pipefail
REMOTE_BIT="$1"
UART_DEV="$2"

if [[ ! -f "${REMOTE_BIT}" ]]; then
  echo "ERROR: Bitstream not found: ${REMOTE_BIT}" >&2
  exit 1
fi

hw_server -s TCP:127.0.0.1:3121 >/tmp/ditdah_hw_server.log 2>&1 &
HWPID=$!
cleanup() {
  kill "${HWPID}" 2>/dev/null || true
  pkill -f "[h]w_server -s TCP:127.0.0.1:3121" 2>/dev/null || true
  wait "${HWPID}" 2>/dev/null || true
  rm -f /tmp/ditdah_hw_server.log
}
trap cleanup EXIT

sleep 2
xsdb -eval "
  connect -url tcp:127.0.0.1:3121
  targets -set -filter {name =~ \"xcvu13p*\"}
  puts \"=== BEFORE PROGRAM ===\"
  puts [targets]
  fpga -f \"${REMOTE_BIT}\"
  puts \"=== AFTER PROGRAM ===\"
  puts [fpga -state]
  disconnect
"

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

echo "=== LIVE UART CAPTURE (${UART_DEV}, 115200 8N1) ==="
nix shell nixpkgs#python3 -c python3 - "${UART_DEV}" <<'PY_EOF'
import os, sys, time, select, termios

dev = sys.argv[1]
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

    def read_for(secs):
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
        return bytes(buf)

    part1 = read_for(2.5)
    os.write(fd, b"PING")
    part2 = read_for(2.0)
    data = (part1 + part2).decode("ascii", errors="replace")
    print(data, end="")
    if not data.endswith("\n"):
        print()
    has_banner = "DITDAH-A1 VU13P SMOKE OK DNA=" in data
    has_echo = all(f"RX:{ch}" in data for ch in "PING")
    print(f"=== VERIFY: banner={has_banner} echo_ping={has_echo} ===")
    if not (has_banner and has_echo):
        sys.exit(1)
finally:
    os.close(fd)
PY_EOF
REMOTE_EOF
