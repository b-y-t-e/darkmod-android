// Letters that a font of the game does not have. Its handwriting has no accented ones at all and shows boxes instead, on a PC as well.
#include "precompiled.h"
#include "renderer/RenderSystem.h"

// The plain letters for the characters from 0x80 on, in the order that strings/*.map give them in the game's fonts.
static const char PLAIN[] =
	"NSCZZ    R AN T dsczz    r anst "
	" nUeuES sUAEC cuOLTDZltdzoae    "
	"AAAAAA CEEEEIIII NOOOOOROUUUUY  "
	"aaaaaa ceeeeiiii nooooorouuuuy y";
static const int NACUTE_BIG = 0x8C, NACUTE = 0x9C, OACUTE_BIG = 0xD3, OACUTE = 0xF3;

static bool Same( const glyphInfo_t &a, const glyphInfo_t &b ) {
	return a.s == b.s && a.t == b.t && a.s2 == b.s2 && a.t2 == b.t2 && !idStr::Icmp( a.shaderName, b.shaderName );
}

/** A plain letter in the place of every missing one, as some of the game's fonts already have it. */
void Port_FillFont( const char *name, fontInfo_t *font ) {
	if ( idStr::FindText( name, "russian", false ) >= 0 ) return;		// its letters are in other places
	const glyphInfo_t missing = font->glyphs[1];		// no text has this character
	const glyphInfo_t box = font->glyphs[NACUTE];
	const bool noNacute = Same( box, font->glyphs[NACUTE_BIG] );		// one picture for both: the box of the fonts that were extended by hand
	for ( int c = 0x80; c <= GLYPH_END; c++ ) {
		const byte plain = PLAIN[c - 0x80];
		if ( plain != ' ' && ( Same( font->glyphs[c], missing ) || noNacute && Same( font->glyphs[c], box ) ) ) font->glyphs[c] = font->glyphs[plain];
	}
}

/** The font of the menus has every Polish letter but this one. Its accent is what the "o" with an accent has above the plain one. */
bool Port_Accent( const fontInfo_t *font, int c, glyphInfo_t &accent, float &right ) {
	if ( c != NACUTE && c != NACUTE_BIG ) return false;
	const glyphInfo_t &n = font->glyphs[c], &o = font->glyphs[c == NACUTE ? 'o' : 'O'];
	accent = font->glyphs[c == NACUTE ? OACUTE : OACUTE_BIG];
	const float above = accent.top - o.top;
	if ( !Same( n, font->glyphs[c == NACUTE ? 'n' : 'N'] ) || Same( accent, o ) || above <= 0 || accent.imageHeight <= above ) return false;
	right = ( n.xSkip - accent.xSkip ) / 2;
	accent.t2 = accent.t + ( accent.t2 - accent.t ) * above / accent.imageHeight;
	accent.imageHeight = above;
	return true;
}
