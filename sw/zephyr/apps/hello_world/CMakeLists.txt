# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

cmake_minimum_required(VERSION 3.20.0)

set(DITDAH_ZEPHYR_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../..)
list(APPEND BOARD_ROOT ${DITDAH_ZEPHYR_ROOT})
list(APPEND SOC_ROOT ${DITDAH_ZEPHYR_ROOT})
list(APPEND DTS_ROOT ${DITDAH_ZEPHYR_ROOT})

find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(ditdah_hello_world)

target_sources(app PRIVATE src/main.c)
zephyr_link_libraries(-Wl,--defsym=_start=__start)
