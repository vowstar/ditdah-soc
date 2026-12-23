// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Unified Verilator C++ harness for Syntheke-generated DitDah-SoC tops:
//   DitDahSocSingleA1, DitDahSocSingleA3, DitDahSocSingleE1, DitDahSocSingleE2,
//   DitDahSocHeteroA1E1E2, DitDahSocHeteroA3A1E1E2.
// Drives up to 4 independent 8N1 virtual UARTs, C++ AXI4 RAM/BootROM responders
// for A1 (64-bit) and A3 (128-bit), and direct StorageArray SRAM preloading for E1/E2.

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <queue>
#include <string>
#include <vector>
#include "verilated.h"

#if defined(SOC_SINGLE_A1)
#include "VDitDahSocSingleA1.h"
#include "VDitDahSocSingleA1___024root.h"
using TopType = VDitDahSocSingleA1;
#elif defined(SOC_SINGLE_A3)
#include "VDitDahSocSingleA3.h"
#include "VDitDahSocSingleA3___024root.h"
using TopType = VDitDahSocSingleA3;
#elif defined(SOC_SINGLE_E1)
#include "VDitDahSocSingleE1.h"
#include "VDitDahSocSingleE1___024root.h"
using TopType = VDitDahSocSingleE1;
#elif defined(SOC_SINGLE_E2)
#include "VDitDahSocSingleE2.h"
#include "VDitDahSocSingleE2___024root.h"
using TopType = VDitDahSocSingleE2;
#elif defined(SOC_HETERO_A1_E1_E2)
#include "VDitDahSocHeteroA1E1E2.h"
#include "VDitDahSocHeteroA1E1E2___024root.h"
using TopType = VDitDahSocHeteroA1E1E2;
#elif defined(SOC_HETERO_A3_A1_E1_E2)
#include "VDitDahSocHeteroA3A1E1E2.h"
#include "VDitDahSocHeteroA3A1E1E2___024root.h"
using TopType = VDitDahSocHeteroA3A1E1E2;
#else
#error "Define one of SOC_SINGLE_A1, SOC_SINGLE_A3, SOC_SINGLE_E1, SOC_SINGLE_E2, SOC_HETERO_A1_E1_E2, SOC_HETERO_A3_A1_E1_E2"
#endif

#include "sram_preload.h"

struct VirtualUart {
    std::string name;
    uint32_t bit_ticks;
    int rx_state = 0;
    uint32_t rx_cnt = 0;
    int rx_bit = 0;
    uint8_t rx_byte = 0;
    std::string captured;
    std::queue<uint8_t> tx_queue;
    int tx_state = 0;
    uint32_t tx_cnt = 0;
    int tx_bit = 0;
    uint8_t tx_shift = 0;
    uint8_t tx_pin = 1;

    VirtualUart(const std::string& n, uint32_t clk_hz, uint32_t baud)
        : name(n), bit_ticks((clk_hz + baud / 2) / baud) {}

    void step(uint8_t dut_tx) {
        switch (rx_state) {
            case 0:
                if (!dut_tx) {
                    rx_state = 1;
                    rx_cnt = bit_ticks / 2;
                }
                break;
            case 1:
                if (rx_cnt > 0) {
                    --rx_cnt;
                } else if (!dut_tx) {
                    rx_state = 2;
                    rx_bit = 0;
                    rx_byte = 0;
                    rx_cnt = bit_ticks - 1;
                } else {
                    rx_state = 0;
                }
                break;
            case 2:
                if (rx_cnt > 0) {
                    --rx_cnt;
                } else {
                    rx_byte |= static_cast<uint8_t>((dut_tx & 1u) << rx_bit);
                    rx_cnt = bit_ticks - 1;
                    if (++rx_bit == 8) rx_state = 3;
                }
                break;
            case 3:
                if (rx_cnt > 0) {
                    --rx_cnt;
                } else {
                    if (dut_tx) {
                        captured.push_back(static_cast<char>(rx_byte));
                        if (rx_byte >= 32 || rx_byte == '\n' || rx_byte == '\r') {
                            std::cout << "[" << name << "] " << static_cast<char>(rx_byte) << std::flush;
                        }
                    }
                    rx_state = 0;
                }
                break;
        }

        if (tx_state == 0) {
            tx_pin = 1;
            if (!tx_queue.empty()) {
                tx_shift = tx_queue.front();
                tx_queue.pop();
                tx_state = 1;
                tx_cnt = bit_ticks - 1;
                tx_pin = 0;
            }
        } else if (tx_cnt > 0) {
            --tx_cnt;
        } else if (tx_state == 1) {
            tx_state = 2;
            tx_bit = 0;
            tx_pin = tx_shift & 1u;
            tx_cnt = bit_ticks - 1;
        } else if (tx_state == 2) {
            if (++tx_bit < 8) {
                tx_pin = (tx_shift >> tx_bit) & 1u;
                tx_cnt = bit_ticks - 1;
            } else {
                tx_state = 3;
                tx_pin = 1;
                tx_cnt = bit_ticks - 1;
            }
        } else {
            tx_state = 0;
            tx_pin = 1;
        }
    }
};

#if defined(SOC_SINGLE_A1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
struct Axi4MemResponder {
    static constexpr uint64_t ROM_BASE = 0x00010000ULL;
    static constexpr uint64_t ROM_SIZE = 0x00010000ULL;
    static constexpr uint64_t RAM_BASE = 0x80000000ULL;
    static constexpr uint64_t RAM_SIZE = 0x00400000ULL; // 4 MiB sim RAM

    std::vector<uint8_t> rom;
    std::vector<uint8_t> ram;

    // Write channel state
    bool w_active = false;
    bool b_valid = false;
    uint64_t w_addr = 0;
    uint32_t w_id = 0;
    uint8_t w_size = 3;
    uint8_t w_burst = 1;
    uint8_t w_len = 0;
    uint8_t w_rem = 0;
    uint8_t b_resp = 0;

    // Read channel state
    bool r_active = false;
    uint64_t r_addr = 0;
    uint32_t r_id = 0;
    uint8_t r_size = 3;
    uint8_t r_burst = 1;
    uint8_t r_len = 0;
    uint8_t r_rem = 0;
    uint64_t r_data = 0;
    uint8_t r_resp = 0;

    Axi4MemResponder() : rom(ROM_SIZE, 0), ram(RAM_SIZE, 0) {}

    static uint64_t next_beat_addr(uint64_t addr, uint8_t size, uint8_t burst, uint8_t len) {
        uint64_t step = 1ULL << size;
        if (burst == 1) return addr + step;
        if (burst == 2) {
            uint64_t wrap_bytes = (static_cast<uint64_t>(len) + 1ULL) * step;
            uint64_t mask = wrap_bytes - 1ULL;
            return (addr & ~mask) | ((addr + step) & mask);
        }
        return addr;
    }

    uint64_t read_u64(uint64_t addr, uint8_t& resp) const {
        uint64_t aligned = addr & ~7ULL;
        const uint8_t* ptr = nullptr;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 8) <= RAM_SIZE) {
            ptr = &ram[aligned - RAM_BASE];
            resp = 0;
        } else if (aligned >= ROM_BASE && (aligned - ROM_BASE + 8) <= ROM_SIZE) {
            ptr = &rom[aligned - ROM_BASE];
            resp = 0;
        } else {
            resp = 2; // SLVERR
            return 0;
        }
        uint64_t v = 0;
        for (int b = 0; b < 8; ++b) v |= static_cast<uint64_t>(ptr[b]) << (8 * b);
        return v;
    }

    uint8_t write_u64(uint64_t addr, uint64_t data, uint8_t strb) {
        uint64_t aligned = addr & ~7ULL;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 8) <= RAM_SIZE) {
            uint8_t* ptr = &ram[aligned - RAM_BASE];
            for (int b = 0; b < 8; ++b) {
                if (strb & (1u << b)) ptr[b] = static_cast<uint8_t>((data >> (8 * b)) & 0xffu);
            }
            return 0;
        }
        return 2; // SLVERR
    }

    void drive_outputs(TopType& top) const {
        top.mem_aw_ready = (!w_active && !b_valid) ? 1 : 0;
        top.mem_w_ready  = w_active ? 1 : 0;
        top.mem_b_valid  = b_valid ? 1 : 0;
        top.mem_b_bits_id   = w_id;
        top.mem_b_bits_resp = b_resp;

        top.mem_ar_ready    = (!r_active) ? 1 : 0;
        top.mem_r_valid     = r_active ? 1 : 0;
        top.mem_r_bits_id   = r_id;
        top.mem_r_bits_data = r_data;
        top.mem_r_bits_resp = r_resp;
        top.mem_r_bits_last = (r_active && r_rem == 0) ? 1 : 0;
    }

    void on_posedge(TopType& top) {
        if (top.reset_reset) {
            w_active = false;
            b_valid = false;
            r_active = false;
            return;
        }

        // Write channel transitions
        if (b_valid && top.mem_b_ready) {
            b_valid = false;
        }
        if (!w_active && !b_valid && top.mem_aw_valid) {
            w_active = true;
            w_addr = top.mem_aw_bits_addr;
            w_id = top.mem_aw_bits_id;
            w_size = top.mem_aw_bits_size;
            w_burst = top.mem_aw_bits_burst;
            w_len = top.mem_aw_bits_len;
            w_rem = top.mem_aw_bits_len;
            b_resp = 0;
        } else if (w_active && top.mem_w_valid) {
            uint8_t wr_resp = write_u64(w_addr, top.mem_w_bits_data, top.mem_w_bits_strb);
            if (wr_resp != 0) b_resp = wr_resp;
            if (top.mem_w_bits_last || w_rem == 0) {
                w_active = false;
                b_valid = true;
            } else {
                w_addr = next_beat_addr(w_addr, w_size, w_burst, w_len);
                --w_rem;
            }
        }

        // Read channel transitions
        if (!r_active && top.mem_ar_valid) {
            r_active = true;
            r_addr = top.mem_ar_bits_addr;
            r_id = top.mem_ar_bits_id;
            r_size = top.mem_ar_bits_size;
            r_burst = top.mem_ar_bits_burst;
            r_len = top.mem_ar_bits_len;
            r_rem = top.mem_ar_bits_len;
            r_data = read_u64(r_addr, r_resp);
        } else if (r_active && top.mem_r_ready) {
            if (r_rem == 0) {
                r_active = false;
            } else {
                r_addr = next_beat_addr(r_addr, r_size, r_burst, r_len);
                --r_rem;
                r_data = read_u64(r_addr, r_resp);
            }
        }
    }
};
#endif

#if defined(SOC_SINGLE_A3) || defined(SOC_HETERO_A3_A1_E1_E2)
struct Axi4MemResponder128 {
    static constexpr uint64_t ROM_BASE = 0x00010000ULL;
    static constexpr uint64_t ROM_SIZE = 0x00010000ULL;
    static constexpr uint64_t RAM_BASE = 0x80000000ULL;
    static constexpr uint64_t RAM_SIZE = 0x00400000ULL; // 4 MiB sim RAM

    std::vector<uint8_t> rom;
    std::vector<uint8_t> ram;

    bool w_active = false;
    bool b_valid = false;
    uint64_t w_addr = 0;
    uint32_t w_id = 0;
    uint8_t w_size = 4;
    uint8_t w_burst = 1;
    uint8_t w_len = 0;
    uint8_t w_rem = 0;
    uint8_t b_resp = 0;

    bool r_active = false;
    uint64_t r_addr = 0;
    uint32_t r_id = 0;
    uint8_t r_size = 4;
    uint8_t r_burst = 1;
    uint8_t r_len = 0;
    uint8_t r_rem = 0;
    uint32_t r_data[4] = {0, 0, 0, 0};
    uint8_t r_resp = 0;

    Axi4MemResponder128() : rom(ROM_SIZE, 0), ram(RAM_SIZE, 0) {}

    static uint64_t next_beat_addr(uint64_t addr, uint8_t size, uint8_t burst, uint8_t len) {
        uint64_t step = 1ULL << size;
        if (burst == 1) return addr + step;
        if (burst == 2) {
            uint64_t wrap_bytes = (static_cast<uint64_t>(len) + 1ULL) * step;
            uint64_t mask = wrap_bytes - 1ULL;
            return (addr & ~mask) | ((addr + step) & mask);
        }
        return addr;
    }

    void read_u128(uint64_t addr, uint32_t out[4], uint8_t& resp) const {
        uint64_t aligned = addr & ~15ULL;
        const uint8_t* ptr = nullptr;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 16) <= RAM_SIZE) {
            ptr = &ram[aligned - RAM_BASE];
            resp = 0;
        } else if (aligned >= ROM_BASE && (aligned - ROM_BASE + 16) <= ROM_SIZE) {
            ptr = &rom[aligned - ROM_BASE];
            resp = 0;
        } else {
            resp = 2; // SLVERR
            out[0] = out[1] = out[2] = out[3] = 0;
            return;
        }
        for (int w = 0; w < 4; ++w) {
            uint32_t v = 0;
            for (int b = 0; b < 4; ++b) {
                v |= static_cast<uint32_t>(ptr[w * 4 + b]) << (8 * b);
            }
            out[w] = v;
        }
    }

    uint8_t write_u128(uint64_t addr, const uint32_t data[4], uint16_t strb) {
        uint64_t aligned = addr & ~15ULL;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 16) <= RAM_SIZE) {
            uint8_t* ptr = &ram[aligned - RAM_BASE];
            for (int w = 0; w < 4; ++w) {
                for (int b = 0; b < 4; ++b) {
                    int idx = w * 4 + b;
                    if (strb & (1u << idx)) {
                        ptr[idx] = static_cast<uint8_t>((data[w] >> (8 * b)) & 0xffu);
                    }
                }
            }
            return 0;
        }
        return 2; // SLVERR
    }

#if defined(SOC_SINGLE_A3)
#define A3_AXI(sig) top.mem_##sig
#else
#define A3_AXI(sig) top.a3Mem_##sig
#endif
    void drive_outputs(TopType& top) const {
        A3_AXI(aw_ready)    = (!w_active && !b_valid) ? 1 : 0;
        A3_AXI(w_ready)     = w_active ? 1 : 0;
        A3_AXI(b_valid)     = b_valid ? 1 : 0;
        A3_AXI(b_bits_id)   = w_id;
        A3_AXI(b_bits_resp) = b_resp;

        A3_AXI(ar_ready)    = (!r_active) ? 1 : 0;
        A3_AXI(r_valid)     = r_active ? 1 : 0;
        A3_AXI(r_bits_id)   = r_id;
        for (int w = 0; w < 4; ++w) A3_AXI(r_bits_data)[w] = r_data[w];
        A3_AXI(r_bits_resp) = r_resp;
        A3_AXI(r_bits_last) = (r_active && r_rem == 0) ? 1 : 0;
    }

    void on_posedge(TopType& top) {
        if (top.reset_reset) {
            w_active = false;
            b_valid = false;
            r_active = false;
            return;
        }

        if (b_valid && A3_AXI(b_ready)) {
            b_valid = false;
        }
        if (!w_active && !b_valid && A3_AXI(aw_valid)) {
            w_active = true;
            w_addr = A3_AXI(aw_bits_addr);
            w_id = A3_AXI(aw_bits_id);
            w_size = A3_AXI(aw_bits_size);
            w_burst = A3_AXI(aw_bits_burst);
            w_len = A3_AXI(aw_bits_len);
            w_rem = A3_AXI(aw_bits_len);
            b_resp = 0;
        } else if (w_active && A3_AXI(w_valid)) {
            uint32_t wbuf[4];
            for (int w = 0; w < 4; ++w) wbuf[w] = A3_AXI(w_bits_data)[w];
            uint8_t wr_resp = write_u128(w_addr, wbuf, static_cast<uint16_t>(A3_AXI(w_bits_strb)));
            if (wr_resp != 0) b_resp = wr_resp;
            if (A3_AXI(w_bits_last) || w_rem == 0) {
                w_active = false;
                b_valid = true;
            } else {
                w_addr = next_beat_addr(w_addr, w_size, w_burst, w_len);
                --w_rem;
            }
        }

        if (!r_active && A3_AXI(ar_valid)) {
            r_active = true;
            r_addr = A3_AXI(ar_bits_addr);
            r_id = A3_AXI(ar_bits_id);
            r_size = A3_AXI(ar_bits_size);
            r_burst = A3_AXI(ar_bits_burst);
            r_len = A3_AXI(ar_bits_len);
            r_rem = A3_AXI(ar_bits_len);
            read_u128(r_addr, r_data, r_resp);
        } else if (r_active && A3_AXI(r_ready)) {
            if (r_rem == 0) {
                r_active = false;
            } else {
                r_addr = next_beat_addr(r_addr, r_size, r_burst, r_len);
                --r_rem;
                read_u128(r_addr, r_data, r_resp);
            }
        }
    }
#undef A3_AXI
};
#endif

static std::vector<uint8_t> load_binary(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        std::cerr << "Failed to open binary: " << path << "\n";
        std::exit(2);
    }
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(in)), {});
}

int main(int argc, char** argv) {
    uint64_t max_cycles = 2000000;
    uint32_t clk_hz = 40000000;
    uint32_t baud = 115200;
    std::string a1_bin, a3_bin, rom_bin, a3_rom_bin, e1_bin, e2_bin;
    std::string expect0, expect1, expect2, expect3;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        auto next = [&]() -> std::string {
            if (i + 1 >= argc) {
                std::cerr << "Missing value for " << arg << "\n";
                std::exit(2);
            }
            return argv[++i];
        };
        if (arg == "--max-cycles") max_cycles = std::stoull(next());
        else if (arg == "--clk-hz") clk_hz = static_cast<uint32_t>(std::stoul(next()));
        else if (arg == "--baud") baud = static_cast<uint32_t>(std::stoul(next()));
        else if (arg == "--a1-bin") a1_bin = next();
        else if (arg == "--a3-bin") a3_bin = next();
        else if (arg == "--rom-bin") rom_bin = next();
        else if (arg == "--a3-rom-bin") a3_rom_bin = next();
        else if (arg == "--e1-bin") e1_bin = next();
        else if (arg == "--e2-bin") e2_bin = next();
        else if (arg == "--expect-uart0") expect0 = next();
        else if (arg == "--expect-uart1") expect1 = next();
        else if (arg == "--expect-uart2") expect2 = next();
        else if (arg == "--expect-uart3") expect3 = next();
    }

    Verilated::commandArgs(argc, argv);
    TopType top;

    VirtualUart uart0("UART0:A1", clk_hz, baud);
    VirtualUart uart1("UART1:E1", clk_hz, baud);
    VirtualUart uart2("UART2:E2", clk_hz, baud);
    VirtualUart uart3("UART3:A3", clk_hz, baud);

#if defined(SOC_SINGLE_A1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
    Axi4MemResponder axi_mem;
    if (!a1_bin.empty()) {
        auto img = load_binary(a1_bin);
        if (img.size() > axi_mem.ram.size()) {
            std::cerr << "A1 binary exceeds sim RAM size\n";
            return 2;
        }
        std::copy(img.begin(), img.end(), axi_mem.ram.begin());
    }
    if (!rom_bin.empty()) {
        auto img = load_binary(rom_bin);
        std::copy_n(img.begin(), std::min(img.size(), axi_mem.rom.size()), axi_mem.rom.begin());
    }
#endif

#if defined(SOC_SINGLE_A3) || defined(SOC_HETERO_A3_A1_E1_E2)
    Axi4MemResponder128 axi_mem_a3;
    if (!a3_bin.empty()) {
        auto img = load_binary(a3_bin);
        if (img.size() > axi_mem_a3.ram.size()) {
            std::cerr << "A3 binary exceeds sim RAM size\n";
            return 2;
        }
        std::copy(img.begin(), img.end(), axi_mem_a3.ram.begin());
    }
    const std::string& eff_a3_rom = !a3_rom_bin.empty() ? a3_rom_bin : rom_bin;
    if (!eff_a3_rom.empty()) {
        auto img = load_binary(eff_a3_rom);
        std::copy_n(img.begin(), std::min(img.size(), axi_mem_a3.rom.size()), axi_mem_a3.rom.begin());
    }
#endif

    if (!e1_bin.empty()) {
        auto img = load_binary(e1_bin);
        preload_e1_sram(&top, img.data(), img.size());
    }
    if (!e2_bin.empty()) {
        auto img = load_binary(e2_bin);
        preload_e2_sram(&top, img.data(), img.size());
    }

    top.clock_clock = 0;
    top.reset_reset = 1;
#if defined(SOC_SINGLE_A1)
    top.uart0_rx = 1;
#elif defined(SOC_SINGLE_A3)
    top.uart3_rx = 1;
#elif defined(SOC_SINGLE_E1)
    top.uart1_rx = 1;
#ifdef HAS_E1_JTAG
    top.jtag_tck = 0;
    top.jtag_trstN = 0;
    top.jtag_tms = 0;
    top.jtag_tdi = 0;
#endif
#elif defined(SOC_SINGLE_E2)
    top.uart2_rx = 1;
#elif defined(SOC_HETERO_A1_E1_E2)
    top.uart0_rx = 1;
    top.uart1_rx = 1;
    top.uart2_rx = 1;
#ifdef HAS_E1_JTAG
    top.e1Jtag_tck = 0;
    top.e1Jtag_trstN = 0;
    top.e1Jtag_tms = 0;
    top.e1Jtag_tdi = 0;
#endif
#elif defined(SOC_HETERO_A3_A1_E1_E2)
    top.uart0_rx = 1;
    top.uart1_rx = 1;
    top.uart2_rx = 1;
    top.uart3_rx = 1;
#ifdef HAS_E1_JTAG
    top.e1Jtag_tck = 0;
    top.e1Jtag_trstN = 0;
    top.e1Jtag_tms = 0;
    top.e1Jtag_tdi = 0;
#endif
#endif

    auto tick = [&]() {
#if defined(SOC_SINGLE_A1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
        axi_mem.drive_outputs(top);
#endif
#if defined(SOC_SINGLE_A3) || defined(SOC_HETERO_A3_A1_E1_E2)
        axi_mem_a3.drive_outputs(top);
#endif
        top.clock_clock = 0;
        top.eval();
#if defined(SOC_SINGLE_A1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
        axi_mem.on_posedge(top);
#endif
#if defined(SOC_SINGLE_A3) || defined(SOC_HETERO_A3_A1_E1_E2)
        axi_mem_a3.on_posedge(top);
#endif
        top.clock_clock = 1;
        top.eval();
    };

    for (int i = 0; i < 16; ++i) tick();
    top.reset_reset = 0;

    bool has_expects = !expect0.empty() || !expect1.empty() || !expect2.empty() || !expect3.empty();
    uint64_t cyc = 0;
    for (; cyc < max_cycles; ++cyc) {
        tick();
#if defined(SOC_SINGLE_A1)
        uart0.step(top.uart0_tx);
        top.uart0_rx = uart0.tx_pin;
#elif defined(SOC_SINGLE_A3)
        uart3.step(top.uart3_tx);
        top.uart3_rx = uart3.tx_pin;
#elif defined(SOC_SINGLE_E1)
        uart1.step(top.uart1_tx);
        top.uart1_rx = uart1.tx_pin;
#elif defined(SOC_SINGLE_E2)
        uart2.step(top.uart2_tx);
        top.uart2_rx = uart2.tx_pin;
#elif defined(SOC_HETERO_A1_E1_E2)
        uart0.step(top.uart0_tx);
        uart1.step(top.uart1_tx);
        uart2.step(top.uart2_tx);
        top.uart0_rx = uart0.tx_pin;
        top.uart1_rx = uart1.tx_pin;
        top.uart2_rx = uart2.tx_pin;
#elif defined(SOC_HETERO_A3_A1_E1_E2)
        uart0.step(top.uart0_tx);
        uart1.step(top.uart1_tx);
        uart2.step(top.uart2_tx);
        uart3.step(top.uart3_tx);
        top.uart0_rx = uart0.tx_pin;
        top.uart1_rx = uart1.tx_pin;
        top.uart2_rx = uart2.tx_pin;
        top.uart3_rx = uart3.tx_pin;
#endif
        if (has_expects) {
            bool ok0 = expect0.empty() || uart0.captured.find(expect0) != std::string::npos;
            bool ok1 = expect1.empty() || uart1.captured.find(expect1) != std::string::npos;
            bool ok2 = expect2.empty() || uart2.captured.find(expect2) != std::string::npos;
            bool ok3 = expect3.empty() || uart3.captured.find(expect3) != std::string::npos;
            if (ok0 && ok1 && ok2 && ok3) break;
        }
    }

    std::cout << "\n=== SIMULATION SUMMARY (cycles=" << cyc << ") ===\n";
#if defined(SOC_SINGLE_A1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
    std::cout << "UART0(A1): " << uart0.captured << "\n";
#endif
#if defined(SOC_SINGLE_E1) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
    std::cout << "UART1(E1): " << uart1.captured << "\n";
#endif
#if defined(SOC_SINGLE_E2) || defined(SOC_HETERO_A1_E1_E2) || defined(SOC_HETERO_A3_A1_E1_E2)
    std::cout << "UART2(E2): " << uart2.captured << "\n";
#endif
#if defined(SOC_SINGLE_A3) || defined(SOC_HETERO_A3_A1_E1_E2)
    std::cout << "UART3(A3): " << uart3.captured << "\n";
#endif

    bool pass = true;
    if (!expect0.empty() && uart0.captured.find(expect0) == std::string::npos) {
        std::cerr << "FAIL: UART0 missing expected substring: " << expect0 << "\n";
        pass = false;
    }
    if (!expect1.empty() && uart1.captured.find(expect1) == std::string::npos) {
        std::cerr << "FAIL: UART1 missing expected substring: " << expect1 << "\n";
        pass = false;
    }
    if (!expect2.empty() && uart2.captured.find(expect2) == std::string::npos) {
        std::cerr << "FAIL: UART2 missing expected substring: " << expect2 << "\n";
        pass = false;
    }
    if (!expect3.empty() && uart3.captured.find(expect3) == std::string::npos) {
        std::cerr << "FAIL: UART3 missing expected substring: " << expect3 << "\n";
        pass = false;
    }
    return pass ? 0 : 1;
}
