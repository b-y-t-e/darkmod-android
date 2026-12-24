#include "texdecode.h"
#include <string.h>

enum { DXT1_RGB = 0x83F0, DXT1 = 0x83F1, DXT3 = 0x83F2, DXT5 = 0x83F3,
	SDXT1_RGB = 0x8C4C, SDXT1 = 0x8C4D, SDXT3 = 0x8C4E, SDXT5 = 0x8C4F, RGTC1 = 0x8DBB, RGTC2 = 0x8DBD, LATC1 = 0x8C70 };

int TexDecodeBpp( unsigned f ) {
	switch ( f ) {
		case DXT1_RGB: case DXT1: case DXT3: case DXT5:
		case SDXT1_RGB: case SDXT1: case SDXT3: case SDXT5: return 4;
		case RGTC2: return 2;
		case RGTC1: case LATC1: return 1;
	}
	return 0;
}

static void ColorBlock( const uint8_t *b, uint8_t out[16][4], bool dxt1, bool opaque ) {
	unsigned c0 = b[0] | b[1] << 8, c1 = b[2] | b[3] << 8;
	int p[4][4];
	auto expand = []( unsigned c, int *o ) {
		int r = c >> 11, g = ( c >> 5 ) & 63, bl = c & 31;
		o[0] = r << 3 | r >> 2; o[1] = g << 2 | g >> 4; o[2] = bl << 3 | bl >> 2; o[3] = 255;
	};
	expand( c0, p[0] );
	expand( c1, p[1] );
	for ( int i = 0; i < 3; i++ ) {
		if ( !dxt1 || c0 > c1 ) {
			p[2][i] = ( 2 * p[0][i] + p[1][i] ) / 3;
			p[3][i] = ( p[0][i] + 2 * p[1][i] ) / 3;
		} else {
			p[2][i] = ( p[0][i] + p[1][i] ) / 2;
			p[3][i] = 0;
		}
	}
	p[2][3] = 255;
	p[3][3] = ( dxt1 && c0 <= c1 && !opaque ) ? 0 : 255;
	uint32_t bits = b[4] | b[5] << 8 | b[6] << 16 | (uint32_t)b[7] << 24;
	for ( int i = 0; i < 16; i++, bits >>= 2 )
		for ( int k = 0; k < 4; k++ )
			out[i][k] = (uint8_t)p[bits & 3][k];
}

static void AlphaBlock( const uint8_t *b, uint8_t out[16] ) {
	int a[8] = { b[0], b[1] };
	if ( a[0] > a[1] )
		for ( int i = 1; i < 7; i++ ) a[i + 1] = ( ( 7 - i ) * a[0] + i * a[1] ) / 7;
	else {
		for ( int i = 1; i < 5; i++ ) a[i + 1] = ( ( 5 - i ) * a[0] + i * a[1] ) / 5;
		a[6] = 0; a[7] = 255;
	}
	uint64_t bits = 0;
	for ( int i = 0; i < 6; i++ ) bits |= (uint64_t)b[2 + i] << ( 8 * i );
	for ( int i = 0; i < 16; i++, bits >>= 3 ) out[i] = (uint8_t)a[bits & 7];
}

bool TexDecode( unsigned f, int w, int h, const uint8_t *src, int srcSize, uint8_t *dst ) {
	const int bpp = TexDecodeBpp( f );
	const bool dxt1 = f == DXT1_RGB || f == DXT1 || f == SDXT1_RGB || f == SDXT1;
	const bool opaque = f == DXT1_RGB || f == SDXT1_RGB;
	const int blockSize = ( dxt1 || bpp == 1 ) ? 8 : 16;
	if ( !bpp || srcSize < ( ( w + 3 ) / 4 ) * ( ( h + 3 ) / 4 ) * blockSize )
		return false;
	for ( int by = 0; by < h; by += 4 )
		for ( int bx = 0; bx < w; bx += 4, src += blockSize ) {
			uint8_t c[16][4] = {}, a[16], g[16];
			if ( bpp == 4 ) {
				ColorBlock( dxt1 ? src : src + 8, c, dxt1, opaque );
				if ( f == DXT5 || f == SDXT5 ) {
					AlphaBlock( src, a );
					for ( int i = 0; i < 16; i++ ) c[i][3] = a[i];
				} else if ( !dxt1 )
					for ( int i = 0; i < 16; i++ ) c[i][3] = ( ( src[i / 2] >> ( i % 2 * 4 ) ) & 15 ) * 17;
			} else {
				AlphaBlock( src, a );
				if ( bpp == 2 ) AlphaBlock( src + 8, g );
				for ( int i = 0; i < 16; i++ ) { c[i][0] = a[i]; if ( bpp == 2 ) c[i][1] = g[i]; }
			}
			for ( int y = 0; y < 4 && by + y < h; y++ )
				for ( int x = 0; x < 4 && bx + x < w; x++ )
					memcpy( dst + ( ( by + y ) * w + bx + x ) * bpp, c[y * 4 + x], bpp );
		}
	return true;
}
