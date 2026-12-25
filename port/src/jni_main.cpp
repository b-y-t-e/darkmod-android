#include <jni.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <chrono>
#include <mutex>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/statvfs.h>
#include <string>
#include <unistd.h>
#include <vector>
#include <GLFW/glfw3.h>
#include "android_port.h"
#include "controls.h"
#include "glfw_input.h"

int TDM_Main( int argc, const char **argv );

static std::string dataDir;		// .../files/darkmod

static JavaVM *vm;
static jclass nativeClass;
static jobject context;
static std::mutex errorLock;
static std::string lastError;	// what the engine printed when it gave up

int Android_ExePath( char *buf, int size ) {
	return snprintf( buf, size, "%s/thedarkmod", dataDir.c_str() );
}

int Android_FreeSpaceMB( const char *path ) {
	struct statvfs s;
	return statvfs( path, &s ) == 0 ? (int)( (uint64_t)s.f_bavail * s.f_frsize >> 20 ) : 1000 * 1024;
}

// The engine prints to stdout; forward it to logcat.
static void *LogThread( void *arg ) {
	FILE *f = fdopen( (int)(intptr_t)arg, "r" );
	char line[1024];
	while ( fgets( line, sizeof( line ), f ) ) {
		__android_log_write( ANDROID_LOG_INFO, "tdm", line );
		if ( const char *error = strstr( line, "Sys_Error: " ) ) {
			std::lock_guard<std::mutex> l( errorLock );
			lastError = error + strlen( "Sys_Error: " );
		}
	}
	return nullptr;
}

// The engine always leaves through quick_exit(). After an error tell the user why.
static void AtExit() {
	fflush( stdout );
	usleep( 200000 );			// let the log thread catch up
	std::lock_guard<std::mutex> l( errorLock );
	JNIEnv *env = nullptr;
	if ( lastError.empty() || vm->AttachCurrentThread( &env, nullptr ) != JNI_OK )
		return;
	for ( char &c : lastError )
		if ( (unsigned char)c > 126 ) c = '?';	// NewStringUTF accepts only valid modified UTF-8
	jmethodID m = env->GetStaticMethodID( nativeClass, "fatalError", "(Landroid/content/Context;Ljava/lang/String;)V" );
	env->CallStaticVoidMethod( nativeClass, m, context, env->NewStringUTF( lastError.c_str() ) );
	if ( env->ExceptionCheck() ) env->ExceptionClear();
}

#define JNI( ret, name ) extern "C" JNIEXPORT ret JNICALL Java_io_github_tdmandroid_Native_##name

JNI( void, run )( JNIEnv *env, jclass self, jobject ctx, jstring dir, jobjectArray jargs ) {
	env->GetJavaVM( &vm );
	nativeClass = (jclass)env->NewGlobalRef( self );
	context = env->NewGlobalRef( ctx );
	at_quick_exit( AtExit );
	const char *d = env->GetStringUTFChars( dir, nullptr );
	dataDir = d;
	env->ReleaseStringUTFChars( dir, d );
	if ( chdir( dataDir.c_str() ) != 0 )
		__android_log_print( ANDROID_LOG_ERROR, "tdm", "cannot enter %s", dataDir.c_str() );
	setenv( "HOME", dataDir.c_str(), 1 );

	int fd[2];
	if ( pipe( fd ) == 0 ) {
		dup2( fd[1], STDOUT_FILENO );
		dup2( fd[1], STDERR_FILENO );
		setvbuf( stdout, nullptr, _IOLBF, 0 );
		pthread_t t;
		pthread_create( &t, nullptr, LogThread, (void *)(intptr_t)fd[0] );
		pthread_detach( t );
	}
	static std::vector<std::string> args = { dataDir + "/thedarkmod" };
	for ( int i = 0, n = env->GetArrayLength( jargs ); i < n; i++ ) {
		jstring s = (jstring)env->GetObjectArrayElement( jargs, i );
		const char *c = env->GetStringUTFChars( s, nullptr );
		args.push_back( c );
		env->ReleaseStringUTFChars( s, c );
	}
	static std::vector<const char *> argv;
	for ( auto &a : args ) argv.push_back( a.c_str() );
	argv.push_back( nullptr );
	TDM_Main( (int)args.size(), argv.data() );
}

JNI( void, setSurface )( JNIEnv *env, jclass, jobject surface ) {
	Port_SetWindow( surface ? ANativeWindow_fromSurface( env, surface ) : nullptr );
}
JNI( void, setAudioFocus )( JNIEnv *, jclass, jboolean have ) { Port_SetAudioFocus( have ); }
JNI( void, key )( JNIEnv *, jclass, jint key, jboolean down ) {
	Port_PostButton( key, down, [=] { Input_Key( key, down ? GLFW_PRESS : GLFW_RELEASE ); } );
}
JNI( void, character )( JNIEnv *, jclass, jint c ) { Port_Post( [=] { Input_Char( c ); } ); }
JNI( void, mouseMove )( JNIEnv *, jclass, jfloat dx, jfloat dy ) { Port_PostMove( dx, dy ); }
JNI( void, menuCursor )( JNIEnv *, jclass, jfloat x, jfloat y ) { Port_Post( [=] { Port_SetMenuCursor( x, y ); } ); }
JNI( void, mouseButton )( JNIEnv *, jclass, jint b, jboolean down ) {
	Port_PostButton( 1000 + b, down, [=] { Input_MouseButton( b, down ? GLFW_PRESS : GLFW_RELEASE ); } );
}
JNI( void, scroll )( JNIEnv *, jclass, jfloat dy ) { Port_Post( [=] { Input_Scroll( dy ); } ); }
JNI( void, padButton )( JNIEnv *, jclass, jint b, jboolean down ) { Input_PadButton( b, down ); }
JNI( void, padAxis )( JNIEnv *, jclass, jint a, jfloat v ) { Input_PadAxis( a, v ); }

JNI( void, state )( JNIEnv *env, jclass, jintArray out ) {
	int now[GS_COUNT];
	Port_GetState( now );
	env->SetIntArrayRegion( out, 0, GS_COUNT, now );
}
// bytes, because the game does not use Unicode
static jbyteArray Bytes( JNIEnv *env, const std::string &s ) {
	jbyteArray a = env->NewByteArray( (jsize)s.size() );
	env->SetByteArrayRegion( a, 0, (jsize)s.size(), (const jbyte *)s.data() );
	return a;
}
static std::string FromBytes( JNIEnv *env, jbyteArray a ) {
	std::string s( env->GetArrayLength( a ), 0 );
	env->GetByteArrayRegion( a, 0, (jsize)s.size(), (jbyte *)s.data() );
	return s;
}
JNI( jbyteArray, bag )( JNIEnv *env, jclass ) { return Bytes( env, Port_GetBag() ); }
JNI( jbyteArray, menu )( JNIEnv *env, jclass ) { return Bytes( env, Port_GetMenu() ); }
JNI( void, choose )( JNIEnv *env, jclass, jbyteArray what, jbyteArray with ) { Port_Menu( FromBytes( env, what ), FromBytes( env, with ) ); }
// width, height, pixels; null while loading, shorter than two when there is no such picture
JNI( jintArray, picture )( JNIEnv *env, jclass, jstring name ) {
	const char *c = env->GetStringUTFChars( name, nullptr );
	const std::string s = c;
	env->ReleaseStringUTFChars( name, c );
	std::vector<int> pixels;
	if ( !Port_GetPicture( s, pixels ) ) return nullptr;
	jintArray a = env->NewIntArray( (jsize)pixels.size() );
	env->SetIntArrayRegion( a, 0, (jsize)pixels.size(), pixels.data() );
	return a;
}
JNI( void, hold )( JNIEnv *, jclass, jint what, jboolean down ) { Port_Hold( what, down ); }
JNI( void, act )( JNIEnv *, jclass, jint what, jint a, jint b ) { Port_Do( what, a, b ); }
JNI( void, move )( JNIEnv *, jclass, jfloat x, jfloat y, jint gait ) { Port_SetMove( x, y, gait ); }
JNI( void, look )( JNIEnv *, jclass, jfloat x, jfloat y ) { Port_SetLook( x, y ); }
