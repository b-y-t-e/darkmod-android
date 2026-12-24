#pragma once
#include <string>

// Turns the engine's desktop GLSL into GLSL ES using real compilers
// (glslang -> SPIR-V -> SPIRV-Cross), so shaders added by future upstream
// versions work without hand editing.
namespace shaderconv {
	enum class Stage { Vertex, Geometry, Fragment };
	struct Result {
		bool ok = false;
		std::string source;			// GLSL ES
		std::string log;
		bool usesClipDistance = false;
	};
	Result Convert( Stage stage, const std::string &desktopSource, int esVersion );
	// Check GLSL ES text with a strict reference compiler (used by the PC test).
	bool ValidateES( Stage stage, const std::string &source, std::string &log );
	// For GPUs without GL_EXT_clip_cull_distance: clip in the fragment shader.
	int EmulateClipDistanceVS( std::string &vertexSource );
	void EmulateClipDistanceFS( std::string &fragmentSource, int count );
}
