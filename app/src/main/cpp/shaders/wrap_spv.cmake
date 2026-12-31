# Converts a binary little-endian SPIR-V file (.spv) into a C++ uint32_t header.
# Deterministic across all NDK/glslc versions (avoids fragile -mfmt=c output).
if(NOT EXISTS "${INPUT}")
    message(FATAL_ERROR "SPIR-V input not found: ${INPUT}")
endif()

file(READ "${INPUT}" SPV_HEX HEX)
string(LENGTH "${SPV_HEX}" HEX_LEN)
if(HEX_LEN EQUAL 0)
    message(FATAL_ERROR "SPIR-V binary is empty: ${INPUT}")
endif()

math(EXPR REMAINDER "${HEX_LEN} % 8")
if(NOT REMAINDER EQUAL 0)
    message(FATAL_ERROR "SPIR-V binary size is not a multiple of 4 bytes (hexLen=${HEX_LEN}): ${INPUT}")
endif()

math(EXPR WORD_COUNT "${HEX_LEN} / 8")
set(WORDS "")
set(IDX 0)
while(IDX LESS HEX_LEN)
    string(SUBSTRING "${SPV_HEX}" ${IDX} 8 W)
    # Little-endian byte swap: b0 b1 b2 b3 -> 0xb3b2b1b0
    string(SUBSTRING "${W}" 0 2 B0)
    string(SUBSTRING "${W}" 2 2 B1)
    string(SUBSTRING "${W}" 4 2 B2)
    string(SUBSTRING "${W}" 6 2 B3)
    if(IDX EQUAL 0)
        set(WORDS "0x${B3}${B2}${B1}${B0}")
    else()
        math(EXPR COL "(${IDX} / 8) % 8")
        if(COL EQUAL 0)
            string(APPEND WORDS ",\n    0x${B3}${B2}${B1}${B0}")
        else()
            string(APPEND WORDS ", 0x${B3}${B2}${B1}${B0}")
        endif()
    endif()
    math(EXPR IDX "${IDX} + 8")
endwhile()

file(WRITE "${OUTPUT}"
"// Auto-generated from binary SPIR-V (${WORD_COUNT} words). Do not edit.\n"
"#pragma once\n"
"#include <cstdint>\n"
"static const uint32_t ${ARRAY_NAME}[] = {\n"
"    ${WORDS}\n"
"};\n"
)
