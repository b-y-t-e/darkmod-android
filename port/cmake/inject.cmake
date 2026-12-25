# Runs right after upstream's project() call (CMAKE_PROJECT_TheDarkMod_INCLUDE).
# Supplies every third-party library upstream asks for, in the version upstream
# itself lists, without touching its CMakeLists.txt.
include(FetchContent)
include("${TDM_VERSIONS_FILE}")
get_filename_component(TDM_PORT_DIR "${CMAKE_CURRENT_LIST_DIR}/.." ABSOLUTE)

set(CMAKE_POLICY_VERSION_MINIMUM 3.5)
set(CMAKE_POLICY_DEFAULT_CMP0077 NEW)
set(CMAKE_FIND_PACKAGE_PREFER_CONFIG ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(BUILD_TESTING OFF)
set(FETCHCONTENT_QUIET ON)

# find_package(X CONFIG) resolves to an empty config; the targets come from here
foreach(p ZLIB minizip CURL OpenAL Ogg Vorbis JPEG PNG ffmpeg pugixml MbedTLS glfw3 doctest tracy)
	file(WRITE "${CMAKE_BINARY_DIR}/tdm_configs/${p}/${p}Config.cmake" "set(${p}_FOUND TRUE)\n")
	set(tdm_dir_${p} "${CMAKE_BINARY_DIR}/tdm_configs/${p}")
endforeach()

function(tdm_get name url)
	FetchContent_Declare(${name} URL "${url}" DOWNLOAD_EXTRACT_TIMESTAMP OFF ${ARGN})
endfunction()
# download only, for libraries whose own build does not suit Android
macro(tdm_populate name url)
	tdm_get(${name} "${url}" SOURCE_SUBDIR tdm-no-cmake)
	FetchContent_MakeAvailable(${name})
endmacro()

# --- zlib comes with Android; minizip is built from the zlib sources
add_library(ZLIB::ZLIB INTERFACE IMPORTED GLOBAL)
target_link_libraries(ZLIB::ZLIB INTERFACE z)
tdm_populate(tdm_zlib "https://github.com/madler/zlib/releases/download/v${TDM_ZLIB_VERSION}/zlib-${TDM_ZLIB_VERSION}.tar.gz")
set(mz "${tdm_zlib_SOURCE_DIR}/contrib/minizip")
foreach(h unzip.h zip.h ioapi.h crypt.h)
	configure_file("${mz}/${h}" "${CMAKE_BINARY_DIR}/tdm_include/minizip/${h}" COPYONLY)
endforeach()
add_library(tdm_minizip STATIC "${mz}/ioapi.c" "${mz}/unzip.c" "${mz}/zip.c")
target_compile_definitions(tdm_minizip PRIVATE MINIZIP_FOPEN_NO_64)
target_include_directories(tdm_minizip PUBLIC "${CMAKE_BINARY_DIR}/tdm_include" "${CMAKE_BINARY_DIR}/tdm_include/minizip")
target_link_libraries(tdm_minizip PUBLIC z)
add_library(minizip::minizip ALIAS tdm_minizip)

# --- header-only libraries
tdm_populate(tdm_doctest "https://github.com/doctest/doctest/archive/refs/tags/v${TDM_DOCTEST_VERSION}.tar.gz")
add_library(doctest::doctest INTERFACE IMPORTED GLOBAL)
target_include_directories(doctest::doctest INTERFACE "${tdm_doctest_SOURCE_DIR}")
tdm_populate(tdm_tracy "https://github.com/wolfpld/tracy/archive/refs/tags/v${TDM_TRACY_VERSION}.tar.gz")
add_library(tracy::tracy INTERFACE IMPORTED GLOBAL)
target_include_directories(tracy::tracy INTERFACE "${tdm_tracy_SOURCE_DIR}/public")
# GLFW: only its header; the port implements the functions on top of EGL
tdm_populate(tdm_glfw "https://github.com/glfw/glfw/archive/refs/tags/${TDM_GLFW_VERSION}.tar.gz")
add_library(glfw INTERFACE IMPORTED GLOBAL)
target_include_directories(glfw INTERFACE "${tdm_glfw_SOURCE_DIR}/include")
target_compile_definitions(glfw INTERFACE GLFW_INCLUDE_NONE)

# --- mbedTLS + curl
set(ENABLE_PROGRAMS OFF)
set(ENABLE_TESTING OFF)
set(MBEDTLS_FATAL_WARNINGS OFF)
set(mbedtls_url "https://github.com/Mbed-TLS/mbedtls/releases/download")
set(mbedtls_file "mbedtls-${TDM_MBEDTLS_VERSION}.tar.bz2")
# the project changed how it names its tags; CMake tries the addresses in turn
tdm_get(tdm_mbedtls "${mbedtls_url}/v${TDM_MBEDTLS_VERSION}/${mbedtls_file}" URL "${mbedtls_url}/mbedtls-${TDM_MBEDTLS_VERSION}/${mbedtls_file}" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_mbedtls)
set(CURL_USE_MBEDTLS ON)
set(MBEDTLS_INCLUDE_DIR "${tdm_mbedtls_SOURCE_DIR}/include" CACHE PATH "" FORCE)
set(MBEDTLS_INCLUDE_DIRS "${tdm_mbedtls_SOURCE_DIR}/include" CACHE PATH "" FORCE)
set(MBEDTLS_LIBRARY mbedtls CACHE STRING "" FORCE)
set(MBEDX509_LIBRARY mbedx509 CACHE STRING "" FORCE)
set(MBEDCRYPTO_LIBRARY mbedcrypto CACHE STRING "" FORCE)
foreach(o BUILD_CURL_EXE CURL_USE_LIBSSH2 CURL_USE_LIBPSL USE_LIBIDN2 USE_NGHTTP2 CURL_BROTLI CURL_ZSTD
		ENABLE_CURL_MANUAL BUILD_LIBCURL_DOCS BUILD_MISC_DOCS CURL_ENABLE_EXPORT_TARGET ENABLE_UNIX_SOCKETS)
	set(${o} OFF)
endforeach()
set(CURL_ZLIB OFF CACHE STRING "" FORCE)
set(CURL_DISABLE_LDAP ON)
set(CURL_DISABLE_INSTALL ON)
set(HTTP_ONLY ON)
set(BUILD_STATIC_LIBS ON)
set(CURL_CA_BUNDLE none)
set(CURL_CA_PATH none)
string(REPLACE "." "_" curl_tag "${TDM_LIBCURL_VERSION}")
tdm_get(tdm_curl "https://github.com/curl/curl/releases/download/curl-${curl_tag}/curl-${TDM_LIBCURL_VERSION}.tar.xz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_curl)
# curl 8.6 sets mbedTLS up before it says how, which mbedTLS 3.6 refuses, so no https address works; newer curl has it right
set(f "${tdm_curl_SOURCE_DIR}/lib/vtls/mbedtls.c")
set(setup "if(mbedtls_ssl_setup(&backend->ssl, &backend->config))")
file(READ "${f}" c)
string(FIND "${c}" "${setup}" setup_at)
string(FIND "${c}" "mbedtls_ssl_conf_rng(" rng_at)
if(setup_at GREATER -1 AND rng_at GREATER setup_at)
	string(REPLACE "${setup}" "if(0)" c "${c}")
	string(FIND "${c}" "  mbedtls_ssl_set_bio(" bio_at)
	if(bio_at LESS rng_at)
		message(FATAL_ERROR "curl ${TDM_LIBCURL_VERSION} sets TLS up in another order; check whether this is still needed")
	endif()
	string(REPLACE "  mbedtls_ssl_set_bio(" "  ${setup} {\n    failf(data, \"mbedTLS: ssl_init failed\");\n    return CURLE_SSL_CONNECT_ERROR;\n  }\n  mbedtls_ssl_set_bio(" c "${c}")
	file(WRITE "${f}" "${c}")
endif()

# --- images
tdm_populate(tdm_jpeg "https://ijg.org/files/jpegsrc.v${TDM_LIBJPEG_VERSION}.tar.gz")
file(GLOB jpeg_src "${tdm_jpeg_SOURCE_DIR}/j*.c")
list(FILTER jpeg_src EXCLUDE REGEX "/(jmem(ansi|name|dos|mac)|jpegtran|jpeg[a-z]*tran)\\.c$")
file(READ "${tdm_jpeg_SOURCE_DIR}/jconfig.txt" jconf)
file(WRITE "${CMAKE_BINARY_DIR}/tdm_include/jpeg/jconfig.h" "${jconf}")
add_library(tdm_libjpeg STATIC ${jpeg_src})
target_include_directories(tdm_libjpeg PUBLIC "${CMAKE_BINARY_DIR}/tdm_include/jpeg" "${tdm_jpeg_SOURCE_DIR}")
add_library(JPEG::JPEG ALIAS tdm_libjpeg)

foreach(o PNG_SHARED PNG_TESTS PNG_TOOLS PNG_EXECUTABLES)
	set(${o} OFF)
endforeach()
set(PNG_STATIC ON)
set(SKIP_INSTALL_ALL ON)
tdm_get(tdm_png "https://github.com/pnggroup/libpng/archive/refs/tags/v${TDM_LIBPNG_VERSION}.tar.gz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_png)
add_library(tdm_pngwrap INTERFACE)
target_link_libraries(tdm_pngwrap INTERFACE png_static)
target_include_directories(tdm_pngwrap INTERFACE "${tdm_png_SOURCE_DIR}" "${tdm_png_BINARY_DIR}")
add_library(PNG::PNG ALIAS tdm_pngwrap)
unset(SKIP_INSTALL_ALL)

# --- audio
set(INSTALL_DOCS OFF)
tdm_get(tdm_ogg "https://github.com/xiph/ogg/archive/refs/tags/v${TDM_OGG_VERSION}.tar.gz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_ogg)
if(NOT TARGET Ogg::ogg)
	add_library(Ogg::ogg ALIAS ogg)
endif()
set(Ogg_DIR "${tdm_dir_Ogg}")
tdm_get(tdm_vorbis "https://github.com/xiph/vorbis/archive/refs/tags/v${TDM_VORBIS_VERSION}.tar.gz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_vorbis)
add_library(tdm_vorbiswrap INTERFACE)
target_link_libraries(tdm_vorbiswrap INTERFACE vorbisfile vorbis ogg)
add_library(vorbis::vorbis ALIAS tdm_vorbiswrap)

set(LIBTYPE STATIC)
foreach(o ALSOFT_UTILS ALSOFT_EXAMPLES ALSOFT_INSTALL ALSOFT_BACKEND_WAVE ALSOFT_INSTALL_CONFIG ALSOFT_INSTALL_HRTF_DATA ALSOFT_INSTALL_AMBDEC_PRESETS)
	set(${o} OFF)
endforeach()
set(ALSOFT_REQUIRE_OPENSL ON)
tdm_get(tdm_openal "https://github.com/kcat/openal-soft/archive/refs/tags/${TDM_OPENAL_VERSION}.tar.gz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_openal)
# OpenAL Soft before 1.23 frees the ring buffer when paused and crashes on resume; newer versions have this very fix
set(opensl_file "${tdm_openal_SOURCE_DIR}/alc/backends/opensl.cpp")
file(READ "${opensl_file}" opensl_text)
string(REPLACE "        mRing.reset();" "        mRing->reset();" opensl_fixed "${opensl_text}")
if(NOT opensl_fixed STREQUAL opensl_text)
	file(WRITE "${opensl_file}" "${opensl_fixed}")
endif()
if(NOT TARGET OpenAL::OpenAL)
	add_library(OpenAL::OpenAL ALIAS OpenAL)
endif()
add_library(tdm_openal_headers INTERFACE)
target_include_directories(tdm_openal_headers INTERFACE "${tdm_openal_SOURCE_DIR}/include")

tdm_get(tdm_pugixml "https://github.com/zeux/pugixml/releases/download/v${TDM_PUGIXML_VERSION}/pugixml-${TDM_PUGIXML_VERSION}.tar.gz" EXCLUDE_FROM_ALL)
FetchContent_MakeAvailable(tdm_pugixml)

# --- ffmpeg: built separately by tools/build_ffmpeg.py
add_library(ffmpeg::ffmpeg INTERFACE IMPORTED GLOBAL)
target_include_directories(ffmpeg::ffmpeg INTERFACE "${TDM_FFMPEG_DIR}/include")
target_link_libraries(ffmpeg::ffmpeg INTERFACE
	"${TDM_FFMPEG_DIR}/lib/libavformat.a" "${TDM_FFMPEG_DIR}/lib/libavcodec.a"
	"${TDM_FFMPEG_DIR}/lib/libswscale.a" "${TDM_FFMPEG_DIR}/lib/libswresample.a"
	"${TDM_FFMPEG_DIR}/lib/libavutil.a")

foreach(p ZLIB minizip CURL OpenAL Ogg Vorbis JPEG PNG ffmpeg pugixml MbedTLS glfw3 doctest tracy)
	set(${p}_DIR "${tdm_dir_${p}}")
endforeach()

# --- texture encoder for GPUs without S3TC
tdm_populate(tdm_etcpak "https://github.com/wolfpld/etcpak/archive/refs/tags/2.1.tar.gz")
add_library(etcpak STATIC "${tdm_etcpak_SOURCE_DIR}/ProcessRGB.cpp" "${tdm_etcpak_SOURCE_DIR}/Tables.cpp" "${tdm_etcpak_SOURCE_DIR}/Dither.cpp")
target_include_directories(etcpak INTERFACE "${tdm_etcpak_SOURCE_DIR}")

# --- shader converter
add_subdirectory("${TDM_PORT_DIR}/shaderconv" "${CMAKE_BINARY_DIR}/shaderconv" EXCLUDE_FROM_ALL)

# --- the official installer's code, which downloads the game files: a library of its own, because the first screen has no engine
tdm_populate(tdm_blake2 "https://github.com/BLAKE2/BLAKE2/archive/refs/tags/${TDM_BLAKE2_VERSION}.tar.gz")
set(installer "${CMAKE_CURRENT_SOURCE_DIR}/tdm_installer")
file(GLOB zipsync_src CONFIGURE_DEPENDS "${installer}/zipsync/*.cpp" "${installer}/zipsync/*.c")
list(FILTER zipsync_src EXCLUDE REGEX "/(StdFilesystem|TestCreator|Fuzzer|TestsMain|HttpServer|Wildcards|CommandLine|CommandLineMain)\\.cpp$")
add_library(gamefiles SHARED EXCLUDE_FROM_ALL "${TDM_PORT_DIR}/gamefiles/gamefiles.cpp" "${installer}/InstallerConfig.cpp" "${installer}/State.cpp" "${installer}/StoredState.cpp"
	${zipsync_src} "${tdm_blake2_SOURCE_DIR}/ref/blake2s-ref.c")
target_include_directories(gamefiles PRIVATE "${TDM_PORT_DIR}/gamefiles" "${installer}" "${installer}/zipsync" "${tdm_blake2_SOURCE_DIR}/ref")
target_compile_definitions(gamefiles PRIVATE TDM_INSTALLER_EXECUTABLE_FILENAME_SUFFIX="")
target_compile_options(gamefiles PRIVATE -fsigned-char -fvisibility=hidden)
target_link_libraries(gamefiles PRIVATE tdm_minizip libcurl_static log)
target_link_options(gamefiles PRIVATE -Wl,--no-undefined -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-z,max-page-size=16384)
set_target_properties(gamefiles PROPERTIES CXX_STANDARD 17 LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")

# --- once upstream has defined its target, add the port's own sources to it
function(tdm_extend_engine)
	file(GLOB port_src CONFIGURE_DEPENDS "${TDM_PORT_DIR}/src/*.cpp")
	target_sources(TheDarkMod PRIVATE ${port_src})
	target_include_directories(TheDarkMod BEFORE PRIVATE "${TDM_PORT_DIR}/include")
	target_link_libraries(TheDarkMod tdm_openal_headers shaderconv etcpak)
	target_compile_options(TheDarkMod PRIVATE "$<$<COMPILE_LANGUAGE:CXX>:-include${TDM_PORT_DIR}/include/tdm_prefix.h>")
	target_compile_definitions(TheDarkMod PRIVATE _LIBCPP_ENABLE_CXX17_REMOVED_FEATURES _LIBCPP_ENABLE_CXX17_REMOVED_RANDOM_SHUFFLE)
	if(ANDROID_ABI STREQUAL "arm64-v8a")
		target_include_directories(TheDarkMod BEFORE PRIVATE "${TDM_PORT_DIR}/include/arm64" "${TDM_PORT_DIR}/third_party")
		# the engine already supports CPUs that translate SSE at compile time
		target_compile_definitions(TheDarkMod PRIVATE __SSE__ __SSE2__ __SSE3__ __SSSE3__ CPUSTRING="arm64")
		# plain char is unsigned on ARM; the engine was written for x86
		target_compile_options(TheDarkMod PRIVATE -fsigned-char)
	else()
		target_compile_options(TheDarkMod PRIVATE -mssse3)
	endif()
	# System.loadLibrary and tools/build_native.py need a fixed name and place, whatever upstream calls it
	set_target_properties(TheDarkMod PROPERTIES OUTPUT_NAME thedarkmod LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")
	target_link_options(TheDarkMod PRIVATE -Wl,--no-undefined -Wl,-Bsymbolic -Wl,-z,max-page-size=16384)
endfunction()
cmake_language(DEFER CALL tdm_extend_engine)
