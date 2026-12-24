// PC test tool: converts one shader and validates the result.
// usage: shaderconv <vert|geom|frag> <es version> <input> <output>
#include "shaderconv.h"
#include <cstdio>
#include <fstream>
#include <sstream>

int main( int argc, char **argv ) {
	if ( argc < 5 )
		return 2;
	using namespace shaderconv;
	std::string kind = argv[1];
	Stage stage = kind == "vert" ? Stage::Vertex : kind == "geom" ? Stage::Geometry : Stage::Fragment;
	std::ifstream in( argv[3], std::ios::binary );
	std::stringstream ss;
	ss << in.rdbuf();
	Result r = Convert( stage, ss.str(), atoi( argv[2] ) );
	if ( !r.ok ) {
		printf( "CONVERT %s\n", r.log.c_str() );
		return 1;
	}
	std::ofstream( argv[4], std::ios::binary ) << r.source;
	std::string log;
	if ( !ValidateES( stage, r.source, log ) ) {
		printf( "VALIDATE %s\n", log.c_str() );
		return 1;
	}
	return 0;
}
