#pragma once
#include <stdint.h>
// Software decoding of desktop texture compression for GPUs without it.
// Returns bytes per pixel of the output (4 = RGBA8, 2 = RG8, 1 = R8), 0 if unknown.
int TexDecodeBpp( unsigned internalFormat );
bool TexDecode( unsigned internalFormat, int w, int h, const uint8_t *src, int srcSize, uint8_t *dst );
