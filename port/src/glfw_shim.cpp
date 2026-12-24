// The part of the GLFW API the engine uses, implemented on EGL and on input
// events coming from the Android activity.
#include <GLFW/glfw3.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#define AL_ALEXT_PROTOTYPES
#include <AL/alc.h>
#include <AL/alext.h>
#include <android/log.h>
#include <android/native_window.h>
#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <iterator>
#include <mutex>
#include <string>
#include <vector>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#include "android_port.h"
#include "glfw_input.h"

#define LOG( ... ) __android_log_print( ANDROID_LOG_INFO, "tdm-window", __VA_ARGS__ )

struct GLFWwindow { int dummy; };
struct GLFWmonitor { int dummy; };
static GLFWwindow theWindow;
static GLFWmonitor theMonitor;
static GLFWmonitor *monitorList[1] = { &theMonitor };
static GLFWvidmode mode = { 1280, 720, 8, 8, 8, 60 };

static EGLDisplay dpy = EGL_NO_DISPLAY;
static EGLConfig config;
static EGLContext ctx = EGL_NO_CONTEXT;
static EGLSurface surface = EGL_NO_SURFACE;
static int swapInterval = 1;

// The Java UI thread hands over windows; the engine thread picks them up.
static std::mutex windowLock;
static std::condition_variable windowCv;
static ANativeWindow *nextWindow, *curWindow;
static bool windowChanged;

enum class Ev { Call, Tap, Move, Press, Release };
struct Event { Ev type; int id; double dx, dy; std::function<void()> fn; };
static std::mutex queueLock;
static std::vector<Event> queue;

static GLFWkeyfun keyCb;
static GLFWcharfun charCb;
static GLFWcursorposfun posCb;
static GLFWmousebuttonfun buttonCb;
static GLFWscrollfun scrollCb;
static GLFWframebuffersizefun sizeCb;
static double mouseX, mouseY;
static std::mutex padLock;
static GLFWgamepadstate pad;
static bool padSeen, padTapped[GLFW_GAMEPAD_BUTTON_LAST + 1];

void Port_Post( std::function<void()> fn ) {
	std::lock_guard<std::mutex> l( queueLock );
	queue.push_back( { Ev::Call, 0, 0, 0, std::move( fn ) } );
}
void Port_PostTap( std::function<void()> fn ) {
	std::lock_guard<std::mutex> l( queueLock );
	queue.push_back( { Ev::Tap, 0, 0, 0, std::move( fn ) } );
}
void Port_PostButton( int id, bool down, std::function<void()> fn ) {
	std::lock_guard<std::mutex> l( queueLock );
	queue.push_back( { down ? Ev::Press : Ev::Release, id, 0, 0, std::move( fn ) } );
}
void Port_PostMove( double dx, double dy ) {
	std::lock_guard<std::mutex> l( queueLock );
	if ( queue.empty() || queue.back().type != Ev::Move )
		queue.push_back( { Ev::Move, 0, 0, 0, nullptr } );
	queue.back().dx += dx;
	queue.back().dy += dy;
}
void Port_SetWindow( ANativeWindow *w ) {
	std::unique_lock<std::mutex> l( windowLock );
	if ( nextWindow )
		ANativeWindow_release( nextWindow );
	nextWindow = w;					// comes with a reference; curWindow holds another one
	windowChanged = true;
	windowCv.notify_all();
	// Android destroys the surface as soon as this returns, so let the engine finish its
	// frame and let go of it first; not for long though, it may be busy loading a mission
	if ( !w )
		windowCv.wait_for( l, std::chrono::seconds( 1 ), [] { return curWindow == nullptr; } );
}

void Input_Key( int key, int action ) { if ( keyCb ) keyCb( &theWindow, key, 0, action, 0 ); }
void Input_Char( unsigned c ) { if ( charCb ) charCb( &theWindow, c ); }
void Input_MouseMove( double dx, double dy ) {
	const double oldX = floor( mouseX ), oldY = floor( mouseY );
	mouseX += dx;
	mouseY += dy;
	// whole pixels: the engine drops fractions, which would make slow movement imprecise
	if ( posCb && ( floor( mouseX ) != oldX || floor( mouseY ) != oldY ) )
		posCb( &theWindow, floor( mouseX ), floor( mouseY ) );
}
void Input_MouseButton( int b, int action ) { if ( buttonCb ) buttonCb( &theWindow, b, action, 0 ); }
void Input_Scroll( double dy ) { if ( scrollCb ) scrollCb( &theWindow, 0, dy ); }
void Input_PadButton( int b, bool down ) {
	std::lock_guard<std::mutex> l( padLock );
	padSeen = true;
	if ( b >= 0 && b <= GLFW_GAMEPAD_BUTTON_LAST ) {
		pad.buttons[b] = down ? GLFW_PRESS : GLFW_RELEASE;
		padTapped[b] |= down;
	}
}
void Input_PadAxis( int a, float v ) {
	std::lock_guard<std::mutex> l( padLock );
	padSeen = true;
	if ( a >= 0 && a <= GLFW_GAMEPAD_AXIS_LAST ) pad.axes[a] = v;
}

static void UpdateMode( ANativeWindow *w ) {
	mode.width = ANativeWindow_getWidth( w );
	mode.height = ANativeWindow_getHeight( w );
}

// Silent while in the background or while another app, such as a call, has the speaker.
enum { NoWindow = 1, NoAudioFocus = 2 };
static void PauseSound( int reason, bool on ) {
	static std::mutex lock;
	static int reasons;
	std::lock_guard<std::mutex> l( lock );
	reasons = on ? reasons | reason : reasons & ~reason;
	ALCcontext *c = alcGetCurrentContext();
	if ( !c ) return;
	if ( reasons ) alcDevicePauseSOFT( alcGetContextsDevice( c ) );
	else alcDeviceResumeSOFT( alcGetContextsDevice( c ) );
}
void Port_SetAudioFocus( bool have ) { PauseSound( NoAudioFocus, !have ); }

// The engine's clock. Unlike the phone's one it never jumps back. It does run in the background:
// engine threads that wait for it to move on would otherwise spin.
void Android_GetTime( timeval *tv ) {
	timespec t;
	clock_gettime( CLOCK_MONOTONIC, &t );
	tv->tv_sec = t.tv_sec;
	tv->tv_usec = t.tv_nsec / 1000;
}

// The engine's own way out leads through code that needs OpenGL. The text is shown by the app, see AtExit().
static void Fatal( const char *why ) {
	printf( "Sys_Error: %s\n", why );
	fflush( stdout );
	quick_exit( 1 );
}

// Swap in the window Java gave us; blocks while the app is in the background,
// which pauses the game.
static void SyncWindow() {
	std::unique_lock<std::mutex> l( windowLock );
	if ( !windowChanged && curWindow )
		return;
	const bool current = eglGetCurrentContext() == ctx && ctx != EGL_NO_CONTEXT;
	if ( surface != EGL_NO_SURFACE ) {
		eglMakeCurrent( dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT );
		eglDestroySurface( dpy, surface );
		surface = EGL_NO_SURFACE;
	}
	if ( curWindow )
		ANativeWindow_release( curWindow );
	curWindow = nullptr;
	windowCv.notify_all();
	if ( !nextWindow ) {
		PauseSound( NoWindow, true );
		windowCv.wait( l, [] { return nextWindow != nullptr; } );
		PauseSound( NoWindow, false );
	}
	curWindow = nextWindow;
	ANativeWindow_acquire( curWindow );
	windowChanged = false;
	UpdateMode( curWindow );
	if ( ctx == EGL_NO_CONTEXT )
		return;
	for ( int i = 0; i < 20; i++ ) {
		surface = eglCreateWindowSurface( dpy, config, curWindow, nullptr );
		if ( surface != EGL_NO_SURFACE ) break;
		LOG( "eglCreateWindowSurface failed: 0x%x", eglGetError() );
		usleep( 50000 );
	}
	if ( current ) {
		eglMakeCurrent( dpy, surface, surface, ctx );
		eglSwapInterval( dpy, swapInterval );		// a property of the surface
	}
	// not here: another engine thread may be preparing the next frame
	Port_Post( [w = mode.width, h = mode.height] { if ( sizeCb ) sizeCb( &theWindow, w, h ); } );
}

int glfwInit() {
	if ( dpy != EGL_NO_DISPLAY )
		return GLFW_TRUE;
	dpy = eglGetDisplay( EGL_DEFAULT_DISPLAY );
	if ( !eglInitialize( dpy, nullptr, nullptr ) ) {
		dpy = EGL_NO_DISPLAY;
		return GLFW_FALSE;
	}
	SyncWindow();
	return GLFW_TRUE;
}
void glfwTerminate() {}
void glfwInitHint( int, int ) {}
void glfwWindowHint( int, int ) {}
int glfwGetPlatform() { return GLFW_PLATFORM_NULL; }
GLFWmonitor **glfwGetMonitors( int *n ) { *n = 1; return monitorList; }
GLFWmonitor *glfwGetPrimaryMonitor() { return &theMonitor; }
const GLFWvidmode *glfwGetVideoMode( GLFWmonitor * ) { return &mode; }

GLFWwindow *glfwCreateWindow( int, int, const char *, GLFWmonitor *, GLFWwindow * ) {
	EGLint n = 0;
	const EGLint attribs[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
		EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE };
	eglChooseConfig( dpy, attribs, &config, 1, &n );
	for ( int minor = 2; n && minor >= 1 && ctx == EGL_NO_CONTEXT; minor-- ) {
		const EGLint ca[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE };
		ctx = eglCreateContext( dpy, config, EGL_NO_CONTEXT, ca );
	}
	if ( ctx == EGL_NO_CONTEXT )
		Fatal( "This device has no OpenGL ES 3.1, which the game needs." );
	PauseSound( 0, true );		// the sound device is new, tell it what was asked before it existed
	{
		std::lock_guard<std::mutex> l( windowLock );
		windowChanged = true;
	}
	SyncWindow();		// creates the surface, waiting if the user has just left the app
	return &theWindow;
}
void glfwDestroyWindow( GLFWwindow * ) {
	eglMakeCurrent( dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT );
	if ( surface != EGL_NO_SURFACE ) eglDestroySurface( dpy, surface );
	if ( ctx != EGL_NO_CONTEXT ) eglDestroyContext( dpy, ctx );
	surface = EGL_NO_SURFACE;
	ctx = EGL_NO_CONTEXT;
}
void glfwMakeContextCurrent( GLFWwindow *w ) {
	eglMakeCurrent( dpy, w ? surface : EGL_NO_SURFACE, w ? surface : EGL_NO_SURFACE, w ? ctx : EGL_NO_CONTEXT );
	if ( w ) eglSwapInterval( dpy, swapInterval );
}
void glfwSwapInterval( int i ) { swapInterval = i < 0 ? 1 : i; eglSwapInterval( dpy, swapInterval ); }
void glfwSwapBuffers( GLFWwindow * ) {
	if ( surface != EGL_NO_SURFACE && !eglSwapBuffers( dpy, surface ) && eglGetError() == EGL_CONTEXT_LOST )
		Fatal( "The graphics driver was restarted." );
	SyncWindow();
}
void glfwSetWindowIcon( GLFWwindow *, int, const GLFWimage * ) {}
void glfwSetWindowSizeLimits( GLFWwindow *, int, int, int, int ) {}
GLFWframebuffersizefun glfwSetFramebufferSizeCallback( GLFWwindow *, GLFWframebuffersizefun f ) { sizeCb = f; return nullptr; }
GLFWwindowclosefun glfwSetWindowCloseCallback( GLFWwindow *, GLFWwindowclosefun ) { return nullptr; }
GLFWkeyfun glfwSetKeyCallback( GLFWwindow *, GLFWkeyfun f ) { keyCb = f; return nullptr; }
GLFWcharfun glfwSetCharCallback( GLFWwindow *, GLFWcharfun f ) { charCb = f; return nullptr; }
GLFWcursorposfun glfwSetCursorPosCallback( GLFWwindow *, GLFWcursorposfun f ) {
	posCb = f;
	static bool started;		// the engine assumes the cursor starts in the centre; it registers again after a mission change
	if ( !started ) {
		started = true;
		mouseX = mode.width / 2;
		mouseY = mode.height / 2;
	}
	return nullptr;
}
GLFWmousebuttonfun glfwSetMouseButtonCallback( GLFWwindow *, GLFWmousebuttonfun f ) { buttonCb = f; return nullptr; }
GLFWscrollfun glfwSetScrollCallback( GLFWwindow *, GLFWscrollfun f ) { scrollCb = f; return nullptr; }
void glfwSetInputMode( GLFWwindow *, int, int ) {}
int glfwRawMouseMotionSupported() { return GLFW_FALSE; }
// A button that is still held stays: the player waits for it.
static void ForgetTaps( std::vector<Event> &events ) {
	for ( size_t i = 0; i < events.size(); ) {
		const auto press = events.begin() + i;
		const auto release = std::find_if( press, events.end(), [&]( const Event &e ) { return e.type == Ev::Release && e.id == press->id; } );
		if ( press->type == Ev::Press && release != events.end() ) {
			events.erase( release );
			events.erase( events.begin() + i );
		} else if ( press->type == Ev::Tap || press->type == Ev::Move ) events.erase( press );
		else i++;
	}
}
// Was the engine away, for example loading or saving, since it was asked last? A tap or a turn carried out so late would come as a surprise.
static bool WasBusy() {
	static std::chrono::steady_clock::time_point last;
	static bool loading;
	const auto now = std::chrono::steady_clock::now(), before = last;
	const bool wasLoading = loading;
	last = now;
	loading = Port_Loading();		// a fast phone needs less than that for a quick load
	return loading || wasLoading || now - before > std::chrono::milliseconds( 500 );
}
// Returns early when the rest has to wait for the next poll.
static void RunEvents() {
	std::vector<Event> now;
	{
		std::lock_guard<std::mutex> l( queueLock );
		now.swap( queue );
	}
	if ( WasBusy() ) ForgetTaps( now );
	std::vector<int> pressed;
	for ( size_t i = 0; i < now.size(); i++ ) {
		Event &e = now[i];
		// Released in the very poll it was pressed in: the engine would not notice. Two pressed in one poll: it loses both,
		// because it reports a press by flipping one bit.
		if ( e.type == Ev::Release ? std::find( pressed.begin(), pressed.end(), e.id ) != pressed.end() : e.type == Ev::Press && !pressed.empty() ) {
			std::lock_guard<std::mutex> l( queueLock );
			queue.insert( queue.begin(), std::make_move_iterator( now.begin() + i ), std::make_move_iterator( now.end() ) );
			return;
		}
		if ( e.type == Ev::Press ) pressed.push_back( e.id );
		if ( e.type == Ev::Move ) Input_MouseMove( e.dx, e.dy );
		else e.fn();
	}
}
void glfwPollEvents() {
	RunEvents();
	Port_UpdateControls();
}
int glfwJoystickIsGamepad( int id ) { std::lock_guard<std::mutex> l( padLock ); return id == GLFW_JOYSTICK_1 && padSeen; }
int glfwGetGamepadState( int id, GLFWgamepadstate *s ) {
	std::lock_guard<std::mutex> l( padLock );
	if ( id != GLFW_JOYSTICK_1 || !padSeen ) return GLFW_FALSE;
	*s = pad;
	for ( int b = 0; b <= GLFW_GAMEPAD_BUTTON_LAST; b++ ) {		// a tap shorter than a frame still counts
		if ( padTapped[b] ) s->buttons[b] = GLFW_PRESS;
		padTapped[b] = false;
	}
	return GLFW_TRUE;
}
static std::string clipboard;
const char *glfwGetClipboardString( GLFWwindow * ) { return clipboard.c_str(); }
void glfwSetClipboardString( GLFWwindow *, const char *s ) { clipboard = s; }
