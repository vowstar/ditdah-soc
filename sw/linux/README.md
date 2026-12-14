# DitDah-A1 Linux Bring-Up Notes

- BootROM (`0x0001_0000`, 64 KiB; `0x1000`, 16 KiB on legacy VU13P shells) passes
  `a0 = mhartid` and `a1 = DTB` and jumps to `0x8000_0000`.
- Generate matching DTS, DTB, and `bootrom.hex` with `sw/bootrom/gen_bootrom.py`:
  ```bash
  python3 sw/bootrom/gen_bootrom.py --harts 4 --vlen 256 --sv48 --ram-mb 40 --clk-hz 40000000
  ```
- Load OpenSBI `fw_payload.bin` (kernel + initramfs) to `0x8000_0000` over JTAG-AXI
  using `targets/fpga_vu13p_pcie/scripts/remote_boot_a1_linux.sh`.
- On `hetero_a1_e1_e2__fpga_vu13p_pcie`, A1 Linux reads E1/E2 UART capture FIFOs
  from `DitDahUartBridge` at `0x1002_0000` (`CH0_DATA` @ `0x10`, `CH1_DATA` @ `0x20`).
