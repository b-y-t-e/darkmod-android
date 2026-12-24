#include "shaderconv.h"

#include <mutex>
#include <regex>
#include <glslang/Public/ResourceLimits.h>
#include <glslang/Public/ShaderLang.h>
#include <SPIRV/GlslangToSpv.h>
#include <spirv_glsl.hpp>

namespace shaderconv {

static EShLanguage ToGlslang( Stage s ) {
	return s == Stage::Vertex ? EShLangVertex : s == Stage::Geometry ? EShLangGeometry : EShLangFragment;
}

static void InitOnce() {
	static std::once_flag once;
	std::call_once( once, [] { glslang::InitializeProcess(); } );
}

static void ReplaceAll( std::string &s, const std::string &from, const std::string &to ) {
	for ( size_t p = 0; ( p = s.find( from, p ) ) != std::string::npos; p += to.size() )
		s.replace( p, from.size(), to );
}

Result Convert( Stage stage, const std::string &desktopSource, int esVersion ) {
	InitOnce();
	Result res;
	std::string src = desktopSource;
	// GLSL ES has no LOD query; upstream has a fallback for when it is missing
	ReplaceAll( src, "GL_ARB_texture_query_lod", "TDM_no_texture_query_lod" );

	// a table that never changes; without "const" it is filled again for every pixel
	ReplaceAll( src, "\nfloat BAYER8_MATRIX[", "\nconst float BAYER8_MATRIX[" );

	// names removed from core GLSL that upstream still uses in places (drivers tolerate them)
	size_t ver = src.find( "#version" ), eol = ver == std::string::npos ? ver : src.find( '\n', ver );
	if ( eol != std::string::npos )
		src.insert( eol + 1, "#define texture2D texture\n#define textureCube texture\n#define texture2DLod textureLod\n#line 2\n" );

	const EShLanguage lang = ToGlslang( stage );
	glslang::TShader shader( lang );
	const char *str = src.c_str();
	shader.setStrings( &str, 1 );
	shader.setEnvInput( glslang::EShSourceGlsl, lang, glslang::EShClientOpenGL, 100 );
	shader.setEnvClient( glslang::EShClientOpenGL, glslang::EShTargetOpenGL_450 );
	shader.setEnvTarget( glslang::EShTargetSpv, glslang::EShTargetSpv_1_0 );
	shader.setAutoMapLocations( true );
	shader.setAutoMapBindings( true );
	static const std::regex versionRe( R"(#version\s+(\d+))" );
	std::smatch m;
	int version = std::regex_search( src, m, versionRe ) ? std::stoi( m[1] ) : 110;
	if ( version < 330 )
		shader.setOverrideVersion( 330 );	// lowest version glslang can turn into SPIR-V

	const EShMessages msgs = EShMsgSpvRules;
	if ( !shader.parse( GetDefaultResources(), 330, ECoreProfile, false, false, msgs ) ) {
		res.log = shader.getInfoLog();
		return res;
	}
	glslang::TProgram program;
	program.addShader( &shader );
	if ( !program.link( msgs ) || !program.mapIO() ) {
		res.log = program.getInfoLog();
		return res;
	}
	std::vector<uint32_t> spirv;
	glslang::SpvOptions opt;
	opt.disableOptimizer = true;
	glslang::GlslangToSpv( *program.getIntermediate( lang ), spirv, &opt );

	try {
		spirv_cross::CompilerGLSL c( std::move( spirv ) );
		auto o = c.get_common_options();
		o.es = true;
		o.version = esVersion;
		o.vulkan_semantics = false;
		o.enable_420pack_extension = false;
		o.fragment.default_float_precision = spirv_cross::CompilerGLSL::Options::Highp;
		o.fragment.default_int_precision = spirv_cross::CompilerGLSL::Options::Highp;
		c.set_common_options( o );

		// The engine links varyings by name and assigns attribute locations and
		// sampler units itself, so drop the numbers glslang had to invent.
		auto r = c.get_shader_resources();
		auto drop = [&c]( const spirv_cross::SmallVector<spirv_cross::Resource> &list, spv::Decoration d ) {
			for ( auto &x : list )
				c.unset_decoration( x.id, d );
		};
		drop( r.stage_inputs, spv::DecorationLocation );
		if ( stage != Stage::Fragment )
			drop( r.stage_outputs, spv::DecorationLocation );
		drop( r.gl_plain_uniforms, spv::DecorationLocation );
		drop( r.sampled_images, spv::DecorationLocation );
		drop( r.sampled_images, spv::DecorationBinding );
		drop( r.uniform_buffers, spv::DecorationBinding );
		res.source = c.compile();
	} catch ( const std::exception &e ) {
		res.log = e.what();
		return res;
	}
	// The engine draws the same surfaces in several passes with different programs
	// and compares depth for equality, which ES only guarantees for invariant positions.
	if ( stage == Stage::Vertex && res.source.find( "invariant gl_Position" ) == std::string::npos ) {
		size_t pos = 0;
		while ( pos < res.source.size() && ( res.source[pos] == '#' || res.source[pos] == '\n' ) )
			pos = res.source.find( '\n', pos ) + 1;
		res.source.insert( pos, "invariant gl_Position;\n" );
	}
	res.usesClipDistance = stage == Stage::Vertex && res.source.find( "gl_ClipDistance" ) != std::string::npos;
	res.ok = true;
	return res;
}

bool ValidateES( Stage stage, const std::string &source, std::string &log ) {
	InitOnce();
	glslang::TShader shader( ToGlslang( stage ) );
	const char *str = source.c_str();
	shader.setStrings( &str, 1 );
	bool ok = shader.parse( GetDefaultResources(), 310, EEsProfile, false, false, EShMsgDefault );
	log = shader.getInfoLog();
	return ok;
}

int EmulateClipDistanceVS( std::string &s ) {
	static const std::regex decl( R"(out\s+(?:highp\s+)?float\s+gl_ClipDistance\[(\d+)\];)" );
	static const std::regex ext( R"(#extension GL_EXT_clip_cull_distance[^\n]*\n)" );
	std::smatch m;
	if ( !std::regex_search( s, m, decl ) )
		return 0;
	int count = std::stoi( m[1] );
	s = std::regex_replace( s, decl, "out highp float tdm_ClipDist[" + std::to_string( count ) + "];" );
	s = std::regex_replace( s, ext, "" );
	ReplaceAll( s, "gl_ClipDistance", "tdm_ClipDist" );
	return count;
}

void EmulateClipDistanceFS( std::string &s, int count ) {
	size_t body = s.find( "void main()" );
	if ( body == std::string::npos )
		return;
	std::string n = std::to_string( count );
	size_t brace = s.find( '{', body );
	s.insert( brace + 1, "\n    for (int tdm_i = 0; tdm_i < " + n + "; tdm_i++) if (tdm_ClipDist[tdm_i] < 0.0) discard;" );
	s.insert( body, "in highp float tdm_ClipDist[" + n + "];\n" );
}

}
