// Presents a desktop OpenGL 3.3 interface on top of OpenGL ES 3.x.
// The engine looks up all GL functions through Android_GLGetProc(), so every
// difference between the two APIs is handled in this file.
#include <EGL/egl.h>
#include <GLES3/gl32.h>
#include <GLES2/gl2ext.h>
#include <android/log.h>
#include <sys/system_properties.h>

#include <algorithm>
#include <map>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>
#include <stdio.h>
#include <string.h>

#include "shaderconv.h"
#include "texdecode.h"
#include "ProcessRGB.hpp"		// etcpak

#define LOG( ... ) __android_log_print( ANDROID_LOG_INFO, "tdm-gl", __VA_ARGS__ )

// desktop-only enums
enum {
	D_BGR = 0x80E0, D_BGRA = 0x80E1, D_FRONT_LEFT = 0x0400, D_CLAMP = 0x2900, D_LOD_BIAS = 0x8501,
	D_SWIZZLE_RGBA = 0x8E46, D_TEXTURE_2D = 0x0DE1, D_POLYGON_OFFSET_LINE = 0x2A02, D_POLYGON_OFFSET_POINT = 0x2A01,
	D_LINE_SMOOTH = 0x0B20, D_FRAMEBUFFER_SRGB = 0x8DB9, D_CLIP_DISTANCE0 = 0x3000, D_MULTISAMPLE = 0x809D,
	D_DEPTH_CLAMP = 0x864F, D_DEPTH_BOUNDS = 0x8890, D_ALPHA_TEST = 0x0BC0, D_LIGHTING = 0x0B50, D_CUBE_SEAMLESS = 0x884F,
	D_PROGRAM_POINT_SIZE = 0x8642, D_STENCIL_INDEX = 0x1901,
};

static struct {
	int version;			// 300, 310, 320
	bool s3tc, rgtc, anisotropic, borderClamp, clipDistance, srgbControl, baseVertex, geometry, bufferStorage;
	std::string baseVertexSuffix, geometryExt;
	std::vector<std::string> extensions;	// as shown to the engine
	std::string versionString;
} es;

template<class F> static F Real( const char *name ) { return (F)eglGetProcAddress( name ); }

static bool HasExt( const char *name ) {
	GLint n = 0;
	glGetIntegerv( GL_NUM_EXTENSIONS, &n );
	for ( int i = 0; i < n; i++ )
		if ( !strcmp( (const char *)glGetStringi( GL_EXTENSIONS, i ), name ) )
			return true;
	return false;
}

// "adb shell setprop debug.tdm.gl 1" logs the driver's own explanation of every GL error.
static void GL_APIENTRY DriverMessage( GLenum, GLenum type, GLuint, GLenum, GLsizei, const GLchar *text, const void * ) {
	static std::map<std::string, int> seen;
	if ( type == GL_DEBUG_TYPE_ERROR && ++seen[text] <= 3 )
		LOG( "driver: %s", text );
}
static void InitDriverMessages() {
	char on[PROP_VALUE_MAX] = "";
	__system_property_get( "debug.tdm.gl", on );
	auto callback = Real<PFNGLDEBUGMESSAGECALLBACKPROC>( "glDebugMessageCallbackKHR" );
	if ( on[0] != '1' || !callback || !HasExt( "GL_KHR_debug" ) ) return;
	callback( DriverMessage, nullptr );
	glEnable( GL_DEBUG_OUTPUT );
	glEnable( GL_DEBUG_OUTPUT_SYNCHRONOUS );
}

static void ForgetPboReads();
static void InitCaps() {
	ForgetPboReads();
	InitDriverMessages();
	GLint major = 3, minor = 0, n = 0;
	glGetIntegerv( GL_MAJOR_VERSION, &major );
	glGetIntegerv( GL_MINOR_VERSION, &minor );
	es.version = major * 100 + minor * 10;
	const bool v32 = es.version >= 320;
	es.s3tc = HasExt( "GL_EXT_texture_compression_s3tc" );
	es.rgtc = HasExt( "GL_EXT_texture_compression_rgtc" );
	es.anisotropic = HasExt( "GL_EXT_texture_filter_anisotropic" );
	es.borderClamp = v32 || HasExt( "GL_EXT_texture_border_clamp" ) || HasExt( "GL_OES_texture_border_clamp" );
	es.clipDistance = HasExt( "GL_EXT_clip_cull_distance" );
	es.srgbControl = HasExt( "GL_EXT_sRGB_write_control" );
	// drivers may hand out entry points they do not support, so go by the extension
	const bool bvExt = HasExt( "GL_EXT_draw_elements_base_vertex" ), bvOes = HasExt( "GL_OES_draw_elements_base_vertex" );
	es.baseVertex = v32 || bvExt || bvOes;
	es.baseVertexSuffix = v32 ? "" : bvExt ? "EXT" : "OES";
	const bool geoExt = HasExt( "GL_EXT_geometry_shader" ), geoOes = HasExt( "GL_OES_geometry_shader" );
	es.geometry = v32 || geoExt || geoOes;
	es.geometryExt = geoExt || !geoOes ? "GL_EXT_geometry_shader" : "GL_OES_geometry_shader";
	es.bufferStorage = HasExt( "GL_EXT_buffer_storage" );

	es.extensions.clear();
	glGetIntegerv( GL_NUM_EXTENSIONS, &n );
	for ( int i = 0; i < n; i++ ) {
		std::string e = (const char *)glGetStringi( GL_EXTENSIONS, i );
		if ( e != "GL_KHR_debug" && e != "GL_EXT_texture_compression_s3tc" )
			es.extensions.push_back( e );
	}
	es.extensions.push_back( "GL_EXT_texture_compression_s3tc" );	// converted in software when missing
	if ( es.version >= 310 ) es.extensions.push_back( "GL_ARB_stencil_texturing" );
	if ( es.bufferStorage ) es.extensions.push_back( "GL_ARB_buffer_storage" );
	es.versionString = std::string( "3.3.0 on " ) + (const char *)glGetString( GL_VERSION );
	LOG( "%s | %s | s3tc=%d rgtc=%d clip=%d basevertex=%d geometry=%d storage=%d border=%d", glGetString( GL_RENDERER ),
		es.versionString.c_str(), es.s3tc, es.rgtc, es.clipDistance, es.baseVertex, es.geometry, es.bufferStorage, es.borderClamp );
}

// ------------------------------------------------------------------ queries

static const GLubyte *w_glGetString( GLenum name ) {
	return name == GL_VERSION ? (const GLubyte *)es.versionString.c_str() : glGetString( name );
}
static const GLubyte *w_glGetStringi( GLenum name, GLuint i ) {
	if ( name != GL_EXTENSIONS ) return glGetStringi( name, i );
	return i < es.extensions.size() ? (const GLubyte *)es.extensions[i].c_str() : nullptr;
}
static void w_glGetIntegerv( GLenum e, GLint *v ) {
	if ( e == GL_NUM_EXTENSIONS ) { *v = (GLint)es.extensions.size(); return; }
	if ( ( e == GL_MAX_GEOMETRY_OUTPUT_VERTICES || e == GL_MAX_GEOMETRY_TOTAL_OUTPUT_COMPONENTS ) && !es.geometry ) { *v = 0; return; }
	glGetIntegerv( e, v );
}

// ------------------------------------------------------------------ state

static bool Unsupported( GLenum cap ) {
	switch ( cap ) {
		case D_TEXTURE_2D: case D_POLYGON_OFFSET_LINE: case D_POLYGON_OFFSET_POINT: case D_LINE_SMOOTH: case D_MULTISAMPLE:
		case D_DEPTH_CLAMP: case D_DEPTH_BOUNDS: case D_ALPHA_TEST: case D_LIGHTING: case D_CUBE_SEAMLESS: case D_PROGRAM_POINT_SIZE:
			return true;
		case D_FRAMEBUFFER_SRGB: return !es.srgbControl;
	}
	return cap >= D_CLIP_DISTANCE0 && cap < D_CLIP_DISTANCE0 + 8 && !es.clipDistance;
}
static void w_glEnable( GLenum cap ) { if ( !Unsupported( cap ) ) glEnable( cap ); }
// Off when it changes nothing: without EXT_float_blend it is an error for 32-bit float textures (ambient occlusion).
static void w_glBlendFunc( GLenum src, GLenum dst ) {
	glBlendFunc( src, dst );
	if ( src == GL_ONE && dst == GL_ZERO ) glDisable( GL_BLEND );
	else glEnable( GL_BLEND );
}
static void w_glDisable( GLenum cap ) { if ( !Unsupported( cap ) ) glDisable( cap ); }
static GLboolean w_glIsEnabled( GLenum cap ) { return Unsupported( cap ) ? GL_FALSE : glIsEnabled( cap ); }
static void w_glClearDepth( double d ) { glClearDepthf( (float)d ); }
static void w_glDepthRange( double n, double f ) { glDepthRangef( (float)n, (float)f ); }

static GLenum FixBuffer( GLenum b ) {
	return ( b == GL_FRONT || b == GL_BACK || ( b >= D_FRONT_LEFT && b <= 0x0403 ) ) ? GL_BACK : b;
}
static void w_glDrawBuffer( GLenum b ) {
	GLint fbo = 0;
	glGetIntegerv( GL_DRAW_FRAMEBUFFER_BINDING, &fbo );
	b = FixBuffer( b );
	if ( fbo && b == GL_BACK ) return;
	if ( b >= GL_COLOR_ATTACHMENT1 && b <= GL_COLOR_ATTACHMENT15 ) {	// ES wants slot i to hold attachment i
		GLenum list[16] = {};
		int i = b - GL_COLOR_ATTACHMENT0;
		list[i] = b;
		glDrawBuffers( i + 1, list );
	} else
		glDrawBuffers( 1, &b );
}
static void w_glReadBuffer( GLenum b ) {
	GLint fbo = 0;
	glGetIntegerv( GL_READ_FRAMEBUFFER_BINDING, &fbo );
	b = FixBuffer( b );
	if ( !( fbo && b == GL_BACK ) ) glReadBuffer( b );
}

// ------------------------------------------------------------------ textures

static void SetSwizzle( GLenum target, const GLint *s ) {
	glTexParameteri( target, GL_TEXTURE_SWIZZLE_R, s[0] );
	glTexParameteri( target, GL_TEXTURE_SWIZZLE_G, s[1] );
	glTexParameteri( target, GL_TEXTURE_SWIZZLE_B, s[2] );
	glTexParameteri( target, GL_TEXTURE_SWIZZLE_A, s[3] );
}
static bool SkipParam( GLenum p ) {
	return p == D_LOD_BIAS || ( p == GL_TEXTURE_MAX_ANISOTROPY_EXT && !es.anisotropic ) || ( p == GL_TEXTURE_BORDER_COLOR && !es.borderClamp );
}
static GLint FixWrap( GLenum p, GLint v ) {
	if ( p == GL_TEXTURE_WRAP_S || p == GL_TEXTURE_WRAP_T || p == GL_TEXTURE_WRAP_R )
		if ( v == D_CLAMP || ( v == GL_CLAMP_TO_BORDER && !es.borderClamp ) ) return GL_CLAMP_TO_EDGE;
	return v;
}
static void w_glTexParameteri( GLenum t, GLenum p, GLint v ) { if ( !SkipParam( p ) ) glTexParameteri( t, p, FixWrap( p, v ) ); }
static void w_glTexParameterf( GLenum t, GLenum p, GLfloat v ) {
	if ( SkipParam( p ) ) return;
	if ( p == GL_TEXTURE_MAX_ANISOTROPY_EXT ) glTexParameterf( t, p, v );
	else glTexParameteri( t, p, FixWrap( p, (GLint)v ) );
}
static void w_glTexParameteriv( GLenum t, GLenum p, const GLint *v ) {
	if ( p == D_SWIZZLE_RGBA ) SetSwizzle( t, v );
	else if ( p == GL_TEXTURE_BORDER_COLOR ) {
		if ( !es.borderClamp ) return;
		// integer border colors are normalised on desktop
		GLfloat f[4];
		for ( int i = 0; i < 4; i++ ) f[i] = v[i] > 0 ? 1.0f : 0.0f;
		glTexParameterfv( t, p, f );
	} else if ( !SkipParam( p ) ) { GLint x = FixWrap( p, *v ); glTexParameteriv( t, p, &x ); }
}
static void w_glTexParameterfv( GLenum t, GLenum p, const GLfloat *v ) { if ( !SkipParam( p ) ) glTexParameterfv( t, p, v ); }

struct TexFormat { GLenum internal, format, type; int channels; bool noAlpha; };
enum { D_ALPHA8 = 0x803C, D_LATC1 = 0x8C70 };

// Pick an ES-legal storage format for a desktop internal format.
static TexFormat PickFormat( GLint internal, GLenum fmt, GLenum type ) {
	const GLenum UB = GL_UNSIGNED_BYTE;
	switch ( internal ) {
		case GL_RED: case GL_R8: return { GL_R8, GL_RED, UB, 1, false };
		case GL_RG: case GL_RG8: case 0x8DBD: return { GL_RG8, GL_RG, UB, 2, false };		// RG_RGTC2
		case 0x8DBB: case D_LATC1: case D_ALPHA8: return { GL_R8, GL_RED, UB, 1, false };	// RED_RGTC1
		case 3: case GL_RGB: case GL_RGB8: case 0x8050: case GL_RGB565: case 0x83F0: return { GL_RGBA8, GL_RGBA, UB, 4, true };
		case GL_SRGB: case GL_SRGB8: case 0x8C4C: return { GL_SRGB8_ALPHA8, GL_RGBA, UB, 4, true };
		case 0x8C42: case GL_SRGB8_ALPHA8: case 0x8C4D: case 0x8C4E: case 0x8C4F: return { GL_SRGB8_ALPHA8, GL_RGBA, UB, 4, false };
		case 0x822C: return { GL_RG16F, GL_RG, GL_HALF_FLOAT, 2, false };					// RG16
		case GL_R16F: return { GL_R16F, GL_RED, GL_HALF_FLOAT, 1, false };
		case GL_RG16F: return { GL_RG16F, GL_RG, GL_HALF_FLOAT, 2, false };
		case GL_RGB16F: case GL_RGBA16F: return { GL_RGBA16F, GL_RGBA, GL_HALF_FLOAT, 4, false };
		case GL_R32F: return { GL_R32F, GL_RED, GL_FLOAT, 1, false };
		case GL_RG32F: return { GL_RG32F, GL_RG, GL_FLOAT, 2, false };
		case GL_RGB32F: case GL_RGBA32F: return { GL_RGBA32F, GL_RGBA, GL_FLOAT, 4, false };
		case GL_R11F_G11F_B10F: return { GL_R11F_G11F_B10F, GL_RGB, GL_FLOAT, 3, false };
		case GL_RGB10_A2: return { GL_RGB10_A2, GL_RGBA, GL_UNSIGNED_INT_2_10_10_10_REV, 4, false };
		case GL_DEPTH_COMPONENT: case GL_DEPTH_COMPONENT24: case 0x81A7: return { GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, 0, false };
		case GL_DEPTH_COMPONENT16: return { GL_DEPTH_COMPONENT16, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, 0, false };
		case GL_DEPTH_COMPONENT32F: return { GL_DEPTH_COMPONENT32F, GL_DEPTH_COMPONENT, GL_FLOAT, 0, false };
		case GL_DEPTH_STENCIL: case GL_DEPTH24_STENCIL8: return { GL_DEPTH24_STENCIL8, GL_DEPTH_STENCIL, GL_UNSIGNED_INT_24_8, 0, false };
		case GL_DEPTH32F_STENCIL8: return { GL_DEPTH32F_STENCIL8, GL_DEPTH_STENCIL, GL_FLOAT_32_UNSIGNED_INT_24_8_REV, 0, false };
		case 4: case GL_RGBA: case GL_RGBA8: case GL_RGBA4: case GL_RGB5_A1: case 0x83F1: case 0x83F2: case 0x83F3:
			return { GL_RGBA8, GL_RGBA, UB, 4, false };
	}
	return { (GLenum)internal, fmt, type, 0, false };
}

static int Channels( GLenum fmt ) {
	return fmt == GL_RED ? 1 : fmt == GL_RG ? 2 : ( fmt == GL_RGB || fmt == D_BGR ) ? 3 : 4;
}

// Repack 8-bit pixels to the wanted channel count and order.
static std::vector<uint8_t> Repack( const uint8_t *src, int w, int h, GLenum fmt, int outCh ) {
	GLint align = 4;
	glGetIntegerv( GL_UNPACK_ALIGNMENT, &align );
	const int inCh = Channels( fmt );
	const bool bgr = fmt == D_BGR || fmt == D_BGRA;
	const size_t pitch = ( (size_t)w * inCh + align - 1 ) / align * align;
	std::vector<uint8_t> out( (size_t)w * h * outCh );
	uint8_t *d = out.data();
	for ( int y = 0; y < h; y++ ) {
		const uint8_t *s = src + y * pitch;
		for ( int x = 0; x < w; x++, s += inCh, d += outCh )
			for ( int c = 0; c < outCh; c++ ) {
				int from = ( bgr && c < 3 ) ? 2 - c : c;
				d[c] = from < inCh ? s[from] : ( c == 3 ? 255 : 0 );
			}
	}
	return out;
}

struct UnpackTight {
	GLint old = 4;
	UnpackTight() { glGetIntegerv( GL_UNPACK_ALIGNMENT, &old ); glPixelStorei( GL_UNPACK_ALIGNMENT, 1 ); }
	~UnpackTight() { glPixelStorei( GL_UNPACK_ALIGNMENT, old ); }
};

static GLenum TexTarget( GLenum t ) {
	return ( t >= GL_TEXTURE_CUBE_MAP_POSITIVE_X && t <= GL_TEXTURE_CUBE_MAP_NEGATIVE_Z ) ? GL_TEXTURE_CUBE_MAP : t;
}

static void w_glTexImage2D( GLenum target, GLint level, GLint internal, GLsizei w, GLsizei h, GLint border, GLenum fmt, GLenum type, const void *data ) {
	TexFormat f = PickFormat( internal, fmt, type );
	if ( internal == D_ALPHA8 && fmt == GL_ALPHA ) fmt = GL_RED;
	if ( !data )
		glTexImage2D( target, level, f.internal, w, h, 0, f.format, f.type, nullptr );
	else if ( type == GL_UNSIGNED_BYTE && f.type == GL_UNSIGNED_BYTE && f.channels && ( Channels( fmt ) != f.channels || fmt == D_BGRA || fmt == D_BGR ) ) {
		std::vector<uint8_t> px = Repack( (const uint8_t *)data, w, h, fmt, f.channels );
		UnpackTight tight;
		glTexImage2D( target, level, f.internal, w, h, 0, f.format, f.type, px.data() );
	} else
		glTexImage2D( target, level, f.internal, w, h, 0, fmt, type, data );
	if ( f.noAlpha )
		glTexParameteri( TexTarget( target ), GL_TEXTURE_SWIZZLE_A, GL_ONE );
	if ( internal == D_ALPHA8 ) {
		static const GLint alphaOnly[] = { GL_ZERO, GL_ZERO, GL_ZERO, GL_RED };
		SetSwizzle( TexTarget( target ), alphaOnly );
	}
}

static void w_glTexSubImage2D( GLenum target, GLint level, GLint x, GLint y, GLsizei w, GLsizei h, GLenum fmt, GLenum type, const void *data ) {
	if ( data && type == GL_UNSIGNED_BYTE && ( fmt == D_BGRA || fmt == D_BGR || fmt == GL_RGB ) ) {	// RGB textures are stored as RGBA
		std::vector<uint8_t> px = Repack( (const uint8_t *)data, w, h, fmt, 4 );
		UnpackTight tight;
		glTexSubImage2D( target, level, x, y, w, h, GL_RGBA, type, px.data() );
	} else
		glTexSubImage2D( target, level, x, y, w, h, fmt, type, data );
}

// GPUs without the desktop formats (Mali among others) get the ones every ES 3
// device has. Plain RGBA would take four to eight times the memory.
static void UploadAsEtc2( GLenum target, GLint level, GLenum internal, int w, int h, int bpp, const uint8_t *px ) {
	// whole blocks, edges repeated, in the B G R A order the encoder expects
	const int bw = ( w + 3 ) / 4, bh = ( h + 3 ) / 4;
	std::vector<uint32_t> img( (size_t)bw * bh * 16 );
	uint32_t *d = img.data();
	bool opaque = true;
	for ( int y = 0; y < bh * 4; y++ )
		for ( int x = 0; x < bw * 4; x++ ) {
			const uint8_t *s = px + ( (size_t)std::min( y, h - 1 ) * w + std::min( x, w - 1 ) ) * bpp;
			const uint32_t r = s[0], g = bpp > 1 ? s[1] : 0, b = bpp > 2 ? s[2] : 0, a = bpp > 3 ? s[3] : 255;
			opaque &= a == 255;
			*d++ = b | g << 8 | r << 16 | a << 24;
		}
	// all levels of a texture need the same format: the first one decides
	static std::unordered_map<GLuint, bool> withAlpha;
	bool alpha = false;
	if ( bpp == 4 ) {
		const bool cube = TexTarget( target ) == GL_TEXTURE_CUBE_MAP;
		GLint tex = 0;
		glGetIntegerv( cube ? GL_TEXTURE_BINDING_CUBE_MAP : GL_TEXTURE_BINDING_2D, &tex );
		if ( level == 0 && !cube ) withAlpha[tex] = !opaque;
		auto it = withAlpha.find( tex );
		alpha = cube || it == withAlpha.end() || it->second;
	}
	const bool srgb = internal >= 0x8C4C && internal <= 0x8C4F;
	const size_t blocks = (size_t)bw * bh;
	std::vector<uint64_t> out( blocks * ( bpp == 1 || ( bpp == 4 && !alpha ) ? 1 : 2 ) );
	GLenum format;
	if ( bpp == 1 ) { format = GL_COMPRESSED_R11_EAC; CompressEacR( img.data(), out.data(), blocks, bw * 4 ); }
	else if ( bpp == 2 ) { format = GL_COMPRESSED_RG11_EAC; CompressEacRg( img.data(), out.data(), blocks, bw * 4 ); }
	else if ( alpha ) {
		format = srgb ? GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC : GL_COMPRESSED_RGBA8_ETC2_EAC;
		CompressEtc2Rgba( img.data(), out.data(), blocks, bw * 4, true );
	} else {
		format = srgb ? GL_COMPRESSED_SRGB8_ETC2 : GL_COMPRESSED_RGB8_ETC2;
		CompressEtc2Rgb( img.data(), out.data(), blocks, bw * 4, true );
	}
	glCompressedTexImage2D( target, level, format, w, h, 0, (GLsizei)( out.size() * 8 ), out.data() );
}

static void w_glCompressedTexImage2D( GLenum target, GLint level, GLenum internal, GLsizei w, GLsizei h, GLint border, GLsizei size, const void *data ) {
	const int bpp = TexDecodeBpp( internal );
	if ( !bpp || ( internal != D_LATC1 && ( bpp == 4 ? es.s3tc : es.rgtc ) ) ) {
		glCompressedTexImage2D( target, level, internal, w, h, border, size, data );
		return;
	}
	std::vector<uint8_t> px( (size_t)w * h * bpp );
	if ( !TexDecode( internal, w, h, (const uint8_t *)data, size, px.data() ) )
		return;
	UploadAsEtc2( target, level, internal, w, h, bpp, px.data() );
	if ( internal == D_LATC1 ) {
		static const GLint luminance[] = { GL_RED, GL_RED, GL_RED, GL_ONE };
		SetSwizzle( TexTarget( target ), luminance );
	}
}

// ES cannot generate mip levels for compressed textures: use the first level
// alone, otherwise the texture would be incomplete and sample as black.
static void w_glGenerateMipmap( GLenum target ) {
	static std::unordered_set<GLuint> limited;
	GLint compressed = 0, tex = 0;
	if ( target == GL_TEXTURE_2D ) {
		glGetTexLevelParameteriv( target, 0, GL_TEXTURE_COMPRESSED, &compressed );
		glGetIntegerv( GL_TEXTURE_BINDING_2D, &tex );
		if ( compressed ) {
			limited.insert( tex );
			glTexParameteri( target, GL_TEXTURE_MAX_LEVEL, 0 );
			return;
		}
		if ( limited.erase( tex ) )
			glTexParameteri( target, GL_TEXTURE_MAX_LEVEL, 1000 );
	}
	glGenerateMipmap( target );
}

static void w_glRenderbufferStorage( GLenum t, GLenum f, GLsizei w, GLsizei h ) {
	glRenderbufferStorage( t, PickFormat( f, GL_RGBA, GL_UNSIGNED_BYTE ).internal, w, h );
}
static void w_glRenderbufferStorageMultisample( GLenum t, GLsizei s, GLenum f, GLsizei w, GLsizei h ) {
	glRenderbufferStorageMultisample( t, s, PickFormat( f, GL_RGBA, GL_UNSIGNED_BYTE ).internal, w, h );
}

// ------------------------------------------------------------------ readback

// ES copies only between matching formats, but a blit converts them too
// (the scene is a float buffer, the textures it is copied to are not).
static void w_glCopyTexSubImage2D( GLenum target, GLint level, GLint xoff, GLint yoff, GLint x, GLint y, GLsizei w, GLsizei h ) {
	GLint tex = 0, drawFbo = 0;
	if ( target == GL_TEXTURE_2D ) glGetIntegerv( GL_TEXTURE_BINDING_2D, &tex );
	if ( !tex ) {
		glCopyTexSubImage2D( target, level, xoff, yoff, x, y, w, h );
		return;
	}
	if ( w <= 0 || h <= 0 ) return;
	const GLboolean scissor = glIsEnabled( GL_SCISSOR_TEST );
	GLuint fbo = 0;
	glGetIntegerv( GL_DRAW_FRAMEBUFFER_BINDING, &drawFbo );
	glGenFramebuffers( 1, &fbo );
	glBindFramebuffer( GL_DRAW_FRAMEBUFFER, fbo );
	glFramebufferTexture2D( GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, target, tex, level );
	glDisable( GL_SCISSOR_TEST );
	glBlitFramebuffer( x, y, x + w, y + h, xoff, yoff, xoff + w, yoff + h, GL_COLOR_BUFFER_BIT, GL_NEAREST );
	if ( scissor ) glEnable( GL_SCISSOR_TEST );
	glBindFramebuffer( GL_DRAW_FRAMEBUFFER, drawFbo );
	glDeleteFramebuffers( 1, &fbo );
}

// ES only guarantees RGBA reads (as float for float targets): read that and convert.
struct PixelRead {
	GLsizei w, h;
	GLenum fmt;
	GLint align;
	bool isFloat;
	size_t Pitch() const { return ( (size_t)w * Channels( fmt ) + align - 1 ) / align * align; }
	size_t SourceSize() const { return (size_t)w * h * ( isFloat ? 16 : 4 ); }
	void Read( GLint x, GLint y, void *dst ) const {
		GLint old = 4;
		glGetIntegerv( GL_PACK_ALIGNMENT, &old );
		glPixelStorei( GL_PACK_ALIGNMENT, 4 );
		glReadPixels( x, y, w, h, GL_RGBA, isFloat ? GL_FLOAT : GL_UNSIGNED_BYTE, dst );
		glPixelStorei( GL_PACK_ALIGNMENT, old );
	}
	void Convert( const void *src, uint8_t *out ) const {
		const int ch = Channels( fmt );
		const bool bgr = fmt == D_BGR || fmt == D_BGRA;
		const size_t pitch = Pitch();
		for ( int j = 0; j < h; j++ )
			for ( int i = 0; i < w; i++ )
				for ( int c = 0; c < ch; c++ ) {
					const size_t from = ( (size_t)j * w + i ) * 4 + ( ( bgr && c < 3 ) ? 2 - c : c );
					out[j * pitch + i * ch + c] = isFloat
						? (uint8_t)( std::min( std::max( ( (const float *)src )[from], 0.0f ), 1.0f ) * 255.0f + 0.5f )
						: ( (const uint8_t *)src )[from];
				}
	}
};

// Reads into a pixel buffer (the light gem does one per frame) must not wait
// for the GPU: they go to a second buffer and are converted when the engine
// fetches the result, some frames later.
struct PboRead { PixelRead read; GLuint staging; size_t stagingSize; GLintptr offset; bool pending; };
static std::unordered_map<GLuint, PboRead> pboReads;

static void ForgetPboReads() { pboReads.clear(); }	// buffer names of a lost context

static void FinishPboRead( GLenum target ) {
	if ( target != GL_PIXEL_PACK_BUFFER || pboReads.empty() ) return;
	GLint pbo = 0;
	glGetIntegerv( GL_PIXEL_PACK_BUFFER_BINDING, &pbo );
	auto it = pboReads.find( pbo );
	if ( it == pboReads.end() || !it->second.pending ) return;
	PboRead &p = it->second;
	p.pending = false;
	std::vector<uint8_t> out( p.read.Pitch() * p.read.h );
	glBindBuffer( target, p.staging );
	if ( const void *src = glMapBufferRange( target, 0, p.read.SourceSize(), GL_MAP_READ_BIT ) ) {
		p.read.Convert( src, out.data() );
		glUnmapBuffer( target );
	}
	glBindBuffer( target, pbo );
	glBufferSubData( target, p.offset, out.size(), out.data() );
}

static void w_glReadPixels( GLint x, GLint y, GLsizei w, GLsizei h, GLenum fmt, GLenum type, void *dst ) {
	const bool color = fmt == GL_RED || fmt == GL_RG || fmt == GL_RGB || fmt == GL_RGBA || fmt == D_BGR || fmt == D_BGRA;
	if ( !color ) return;		// depth and stencil reads exist only in debug tools
	if ( type != GL_UNSIGNED_BYTE ) {
		glReadPixels( x, y, w, h, fmt, type, dst );
		return;
	}
	GLint pbo = 0, fbo = 0, align = 4, comp = GL_UNSIGNED_NORMALIZED;
	glGetIntegerv( GL_PIXEL_PACK_BUFFER_BINDING, &pbo );
	glGetIntegerv( GL_READ_FRAMEBUFFER_BINDING, &fbo );
	glGetIntegerv( GL_PACK_ALIGNMENT, &align );
	if ( fbo )
		glGetFramebufferAttachmentParameteriv( GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE, &comp );
	const PixelRead read = { w, h, fmt, align, comp == GL_FLOAT };
	if ( pbo ) {
		PboRead &p = pboReads[pbo];
		p.pending = false;
		if ( fmt == GL_RGBA && !read.isFloat ) {
			glReadPixels( x, y, w, h, fmt, type, dst );
			return;
		}
		if ( !p.staging ) glGenBuffers( 1, &p.staging );
		glBindBuffer( GL_PIXEL_PACK_BUFFER, p.staging );
		if ( p.stagingSize != read.SourceSize() ) {
			p.stagingSize = read.SourceSize();
			glBufferData( GL_PIXEL_PACK_BUFFER, p.stagingSize, nullptr, GL_STREAM_READ );
		}
		read.Read( x, y, nullptr );
		glBindBuffer( GL_PIXEL_PACK_BUFFER, pbo );
		p.read = read;
		p.offset = (GLintptr)dst;
		p.pending = true;
	} else if ( fmt == GL_RGBA && !read.isFloat )
		glReadPixels( x, y, w, h, fmt, type, dst );
	else {
		std::vector<float> px( read.SourceSize() / sizeof( float ) );
		read.Read( x, y, px.data() );
		read.Convert( px.data(), (uint8_t *)dst );
	}
}

// ------------------------------------------------------------------ buffers

static void *w_glMapBuffer( GLenum target, GLenum access ) {
	FinishPboRead( target );
	GLint size = 0;
	glGetBufferParameteriv( target, GL_BUFFER_SIZE, &size );
	GLbitfield bits = access == 0x88B8 ? GL_MAP_READ_BIT : access == 0x88B9 ? GL_MAP_WRITE_BIT : ( GL_MAP_READ_BIT | GL_MAP_WRITE_BIT );
	return glMapBufferRange( target, 0, size, bits );
}
static void w_glGetBufferSubData( GLenum target, GLintptr off, GLsizeiptr size, void *data ) {
	FinishPboRead( target );
	if ( void *p = glMapBufferRange( target, off, size, GL_MAP_READ_BIT ) ) {
		memcpy( data, p, size );
		glUnmapBuffer( target );
	}
}
static void w_glDeleteBuffers( GLsizei n, const GLuint *ids ) {
	for ( int i = 0; i < n; i++ ) {
		auto it = pboReads.find( ids[i] );
		if ( it != pboReads.end() ) {
			glDeleteBuffers( 1, &it->second.staging );
			pboReads.erase( it );
		}
	}
	glDeleteBuffers( n, ids );
}
static void w_glBufferStorage( GLenum target, GLsizeiptr size, const void *data, GLbitfield flags ) {
	static const auto f = Real<PFNGLBUFFERSTORAGEEXTPROC>( "glBufferStorageEXT" );
	f( target, size, data, flags );
}

// ------------------------------------------------------------------ drawing

// GLES 3.0/3.1 may lack base-vertex draws: shift the attribute pointers instead.
struct Attrib { GLint size; GLenum type; GLboolean norm; GLsizei stride; const void *ptr; GLint buffer; bool on; };
static std::unordered_map<GLuint, std::map<GLuint, Attrib>> vaos;
static GLuint curVao;

static void w_glBindVertexArray( GLuint v ) { curVao = v; glBindVertexArray( v ); }
static void w_glEnableVertexAttribArray( GLuint i ) { vaos[curVao][i].on = true; glEnableVertexAttribArray( i ); }
static void w_glDisableVertexAttribArray( GLuint i ) { vaos[curVao][i].on = false; glDisableVertexAttribArray( i ); }
static void w_glVertexAttribPointer( GLuint i, GLint size, GLenum type, GLboolean norm, GLsizei stride, const void *ptr ) {
	if ( !es.baseVertex ) {
		Attrib &a = vaos[curVao][i];
		GLint buf = 0;
		glGetIntegerv( GL_ARRAY_BUFFER_BINDING, &buf );
		a = { size, type, norm, stride, ptr, buf, a.on };
	}
	glVertexAttribPointer( i, size, type, norm, stride, ptr );
}
template<class Draw> static void WithBaseVertex( GLint base, Draw draw ) {
	GLint old = 0;
	glGetIntegerv( GL_ARRAY_BUFFER_BINDING, &old );
	auto shift = [&]( GLint b ) {
		for ( auto &[i, a] : vaos[curVao] )
			if ( a.on ) {
				glBindBuffer( GL_ARRAY_BUFFER, a.buffer );
				glVertexAttribPointer( i, a.size, a.type, a.norm, a.stride, (const char *)a.ptr + (intptr_t)b * a.stride );
			}
	};
	if ( base ) shift( base );
	draw();
	if ( base ) shift( 0 );
	glBindBuffer( GL_ARRAY_BUFFER, old );
}
static void w_glDrawElementsBaseVertex( GLenum mode, GLsizei n, GLenum type, const void *idx, GLint base ) {
	if ( es.baseVertex ) {
		static const auto f = Real<PFNGLDRAWELEMENTSBASEVERTEXPROC>( ( "glDrawElementsBaseVertex" + es.baseVertexSuffix ).c_str() );
		f( mode, n, type, idx, base );
	} else
		WithBaseVertex( base, [&] { glDrawElements( mode, n, type, idx ); } );
}
static void w_glDrawElementsInstancedBaseVertex( GLenum mode, GLsizei n, GLenum type, const void *idx, GLsizei inst, GLint base ) {
	if ( es.baseVertex ) {
		static const auto f = Real<PFNGLDRAWELEMENTSINSTANCEDBASEVERTEXPROC>( ( "glDrawElementsInstancedBaseVertex" + es.baseVertexSuffix ).c_str() );
		f( mode, n, type, idx, inst, base );
	} else
		WithBaseVertex( base, [&] { glDrawElementsInstanced( mode, n, type, idx, inst ); } );
}

// ------------------------------------------------------------------ shaders

// the engine passes "0 values at null", which some drivers report as an error
static void w_glUniform2fv( GLint loc, GLsizei n, const GLfloat *v ) { if ( n > 0 ) glUniform2fv( loc, n, v ); }

struct ShaderInfo { std::string source; int clipCount = 0; GLenum type = 0; bool dropped = false; };
static std::unordered_map<GLuint, ShaderInfo> shaders;
// Stages of programs not linked yet. The engine deletes shaders right after
// attaching them, so whatever linking needs is copied here.
struct AttachedStage { GLuint shader; ShaderInfo info; };
static std::unordered_map<GLuint, std::vector<AttachedStage>> attached;

static void Upload( GLuint shader, const std::string &s ) {
	const char *p = s.c_str();
	GLint len = (GLint)s.size();
	glShaderSource( shader, 1, &p, &len );
}

// Without geometry shader support the program is linked without that stage;
// upstream uses it only for an optional outline style that is off by default.
static GLuint w_glCreateShader( GLenum type ) {
	const bool drop = type == GL_GEOMETRY_SHADER && !es.geometry;
	GLuint id = glCreateShader( drop ? GL_VERTEX_SHADER : type );
	ShaderInfo info;
	info.type = type;
	info.dropped = drop;
	shaders[id] = info;
	return id;
}
static void w_glAttachShader( GLuint program, GLuint shader ) {
	ShaderInfo &info = shaders[shader];
	if ( !info.dropped ) glAttachShader( program, shader );
	attached[program].push_back( { shader, info } );
}
static void w_glDeleteShader( GLuint shader ) {
	shaders.erase( shader );
	glDeleteShader( shader );
}

static void w_glShaderSource( GLuint shader, GLsizei n, const GLchar *const *str, const GLint *len ) {
	std::string src;
	for ( int i = 0; i < n; i++ )
		src.append( str[i], len && len[i] >= 0 ? len[i] : strlen( str[i] ) );
	ShaderInfo &info = shaders[shader];
	if ( info.dropped ) {
		Upload( shader, "#version 300 es\nvoid main() { gl_Position = vec4( 0.0 ); }\n" );
		return;
	}
	using shaderconv::Stage;
	const GLenum type = info.type;
	Stage stage = type == GL_VERTEX_SHADER ? Stage::Vertex : type == GL_FRAGMENT_SHADER ? Stage::Fragment : Stage::Geometry;
	shaderconv::Result r = shaderconv::Convert( stage, src, es.version );
	if ( !r.ok ) {
		LOG( "shader conversion failed:\n%s", r.log.c_str() );
		Upload( shader, src );		// the driver will report the error to the engine
		return;
	}
	info.source = std::move( r.source );
	if ( type == GL_GEOMETRY_SHADER ) {
		size_t ext = info.source.find( "GL_EXT_geometry_shader" );
		if ( ext != std::string::npos ) info.source.replace( ext, 22, es.geometryExt );
	}
	if ( r.usesClipDistance && !es.clipDistance )
		info.clipCount = shaderconv::EmulateClipDistanceVS( info.source );
	Upload( shader, info.source );
}

static void w_glLinkProgram( GLuint program ) {
	std::vector<AttachedStage> stages = std::move( attached[program] );
	attached.erase( program );
	int clip = 0;
	bool vertex = false, fragment = false, dropped = false;
	for ( const AttachedStage &st : stages ) {
		dropped |= st.info.dropped;
		clip = std::max( clip, st.info.clipCount );
		vertex |= st.info.type == GL_VERTEX_SHADER;
		fragment |= st.info.type == GL_FRAGMENT_SHADER;
	}
	if ( vertex && !fragment ) {	// depth/stencil-only programs: ES refuses to link them without this stage
		AttachedStage st;
		st.info.type = GL_FRAGMENT_SHADER;
		st.info.source = "#version " + std::to_string( es.version ) + " es\nvoid main() {}\n";
		st.shader = glCreateShader( GL_FRAGMENT_SHADER );
		Upload( st.shader, st.info.source );
		glCompileShader( st.shader );
		glAttachShader( program, st.shader );
		glDeleteShader( st.shader );
		stages.push_back( st );
	}
	if ( clip || dropped )
		for ( AttachedStage &st : stages )
			if ( st.info.type == GL_FRAGMENT_SHADER ) {
				if ( dropped )		// its inputs came from the missing stage: draw nothing
					st.info.source = "#version " + std::to_string( es.version ) + " es\nvoid main() { discard; }\n";
				else
					shaderconv::EmulateClipDistanceFS( st.info.source, clip );
				GLuint fs = glCreateShader( GL_FRAGMENT_SHADER );
				Upload( fs, st.info.source );
				glCompileShader( fs );
				glDetachShader( program, st.shader );
				glAttachShader( program, fs );
				glDeleteShader( fs );
			}
	glLinkProgram( program );
}

// ------------------------------------------------------------------ lookup

static intptr_t Nothing() { return 0; }		// legacy GL calls from debug tools

#define WRAP( name ) { #name, (void *)w_##name }
static const std::unordered_map<std::string, void *> wrappers = {
	WRAP( glGetString ), WRAP( glGetStringi ), WRAP( glGetIntegerv ), WRAP( glEnable ), WRAP( glBlendFunc ), WRAP( glDisable ), WRAP( glIsEnabled ),
	WRAP( glClearDepth ), WRAP( glDepthRange ), WRAP( glDrawBuffer ), WRAP( glReadBuffer ),
	WRAP( glTexParameteri ), WRAP( glTexParameterf ), WRAP( glTexParameteriv ), WRAP( glTexParameterfv ),
	WRAP( glTexImage2D ), WRAP( glTexSubImage2D ), WRAP( glCompressedTexImage2D ), WRAP( glGenerateMipmap ),
	WRAP( glRenderbufferStorage ), WRAP( glRenderbufferStorageMultisample ), WRAP( glReadPixels ), WRAP( glCopyTexSubImage2D ),
	WRAP( glMapBuffer ), WRAP( glGetBufferSubData ), WRAP( glBufferStorage ), WRAP( glDeleteBuffers ),
	WRAP( glBindVertexArray ), WRAP( glEnableVertexAttribArray ), WRAP( glDisableVertexAttribArray ), WRAP( glVertexAttribPointer ),
	WRAP( glDrawElementsBaseVertex ), WRAP( glDrawElementsInstancedBaseVertex ),
	WRAP( glCreateShader ), WRAP( glAttachShader ), WRAP( glDeleteShader ), WRAP( glShaderSource ), WRAP( glLinkProgram ), WRAP( glUniform2fv ),
};
// desktop calls with no ES counterpart and nothing to do
static const char *const ignored[] = { "glPolygonMode", "glGetTexImage", "glGetCompressedTexImage", "glDrawPixels" };

void *Android_GLGetProc( const char *name ) {
	if ( !strcmp( name, "glGetString" ) )		// first thing the loader asks for, with a context current
		InitCaps();
	auto it = wrappers.find( name );
	if ( it != wrappers.end() )
		return it->second;
	for ( const char *i : ignored )
		if ( !strcmp( i, name ) )
			return (void *)Nothing;
	void *p = (void *)eglGetProcAddress( name );
	return p ? p : (void *)Nothing;
}
