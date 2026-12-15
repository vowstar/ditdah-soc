#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Stream Syntheke-generated + memory-replaced RTL and VU13P target shell to a
# remote Vivado host, run build_vu13p.tcl, and pull reports and bitstream back.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../.." && pwd)"

FPGA_HOST="${1:-${FPGA_HOST:-}}"
DESIGN="${2:-${DESIGN:-vu13p_4h_rvv_stress}}"
if [[ -z "${FPGA_HOST}" ]]; then
  echo "Usage: FPGA_HOST=<ssh-host> $0 [ssh-host] [design]" >&2
  exit 2
fi

FPGA_PART="${FPGA_PART:-xcvu13p-fhgb2104-2-e}"
CPU_CLK_MHZ="${CPU_CLK_MHZ:-40}"
URAM_MB="${URAM_MB:-40}"
RTL_USP_DIR="${REPO_ROOT}/build/${DESIGN}/rtl_usp"
REMOTE_DIR="${REMOTE_DIR:-/tmp/ditdah-soc-${DESIGN}}"
LOCAL_OUT="${LOCAL_OUT:-${REPO_ROOT}/build/vu13p_${DESIGN}}"
SSH_OPTS=(-o BatchMode=yes -o ConnectTimeout=15)

if [[ ! -f "${RTL_USP_DIR}/filelist.f" ]]; then
  echo "ERROR: Missing ${RTL_USP_DIR}/filelist.f; run 'make fpga-rtl DESIGN=${DESIGN}' first." >&2
  exit 1
fi

mkdir -p "${LOCAL_OUT}"

TAR_PATHS=(
  "build/${DESIGN}/rtl_usp"
  tech/fpga_xilinx_usp
  targets/fpga_vu13p_pcie
  sw/bootrom
)
if [[ -f "${REPO_ROOT}/build/bootrom_4h/bootrom.hex" ]]; then
  TAR_PATHS+=("build/bootrom_4h/bootrom.hex")
fi

echo "[build] Staging Syntheke RTL (${DESIGN}) and VU13P shell to ${FPGA_HOST}:${REMOTE_DIR}"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" "rm -rf '${REMOTE_DIR}' && mkdir -p '${REMOTE_DIR}/out'"
tar -C "${REPO_ROOT}" -cf - "${TAR_PATHS[@]}" | \
  ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" "tar -C '${REMOTE_DIR}' -xf -"

echo "[build] Running Vivado batch build (design=${DESIGN}, part=${FPGA_PART})"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" bash -s -- "${REMOTE_DIR}" "${DESIGN}" "${FPGA_PART}" "${CPU_CLK_MHZ}" "${URAM_MB}" <<'REMOTE_EOF'
set -euo pipefail
REMOTE_DIR="$1"
DESIGN="$2"
FPGA_PART="$3"
CPU_CLK_MHZ="$4"
URAM_MB="$5"
cd "${REMOTE_DIR}"
export XILINX_LOCAL_USER_DATA=no
export DESIGN="${DESIGN}"
export FPGA_PART="${FPGA_PART}"
export CPU_CLK_MHZ="${CPU_CLK_MHZ}"
export URAM_MB="${URAM_MB}"
export RTL_DIR="${REMOTE_DIR}/build/${DESIGN}/rtl_usp"
export OUT_DIR="${REMOTE_DIR}/out"
vivado -mode batch -nojournal -nolog -source "${REMOTE_DIR}/targets/fpga_vu13p_pcie/tcl/build_vu13p.tcl" \
  2>&1 | tee "${REMOTE_DIR}/out/vivado_build.log"
REMOTE_EOF

echo "[build] Pulling reports and bitstream to ${LOCAL_OUT}"
ssh "${SSH_OPTS[@]}" "${FPGA_HOST}" "tar -C '${REMOTE_DIR}/out' -cf - ." | \
  tar -C "${LOCAL_OUT}" -xf -

echo "[build] Done -> ${LOCAL_OUT}"
