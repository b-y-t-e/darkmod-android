#pragma once
// Glue between the Java app, the GLFW replacement and the engine.
#include <functional>
void Port_Post( std::function<void()> fn );		// run on the engine thread at the next input poll
void Port_PostButton( int id, bool down, std::function<void()> fn );	// same, but a quick tap lasts at least one poll
void Port_PostMove( double dx, double dy );		// look around; merged, the engine takes few events per poll
void Port_SetWindow( struct ANativeWindow *w );
void Port_SetAudioFocus( bool have );
bool Port_InMenu();								// a menu, a loading screen: anything but play
bool Port_CanOpenMenu();						// Esc would open the game's menu
void Port_SetMenuCursor( float x, float y );	// 0..1 across the screen
