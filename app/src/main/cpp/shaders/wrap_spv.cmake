file(READ "${INPUT}" SPV_BODY)
string(STRIP "${SPV_BODY}" SPV_BODY)
string(REGEX REPLACE ";+$" "" SPV_BODY "${SPV_BODY}")
file(WRITE "${OUTPUT}"
"#pragma once\n#include <cstdint>\nstatic const uint32_t ${ARRAY_NAME}[] = ${SPV_BODY};\n"
)
