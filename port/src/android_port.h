#pragma once
// Glue between the Java app, the GLFW replacement and the engine.
#include <functional>
#include <string>
#include <vector>
void Port_Post( std::function<void()> fn );		// run on the engine thread at the next input poll
void Port_PostButton( int id, bool down, std::function<void()> fn );	// same, but a quick tap lasts at least one poll
void Port_PostTap( std::function<void()> fn );	// same, but forgotten when the engine was too busy to answer at once
void Port_PostMove( double dx, double dy );		// look around; merged, the engine takes few events per poll
void Port_SetWindow( struct ANativeWindow *w );
void Port_SetAudioFocus( bool have );
void Port_SetMenuCursor( float x, float y );	// 0..1 across the screen

// menu.cpp: the gamepad in the game's menus, on the engine thread
void Menu_Move( float dx, float dy );			// in screen heights
void Menu_Step( int dx, int dy );				// to the next button
void Menu_Scroll( int dy );
bool Menu_Dialog( class idUserInterface *gui );	// a window that has to be answered first

// controls.cpp: the app's own controls; numbers as in controls.h
void Port_UpdateControls();						// engine thread, once per input poll
bool Port_Loading();								// a mission is being loaded; engine thread
void Port_GetState( int *out );
std::string Port_GetBag();
bool Port_GetPicture( const std::string &name, std::vector<int> &out );	// false: not loaded yet, ask again
void Port_Hold( int what, bool down );
void Port_Do( int what, int a, int b );
void Port_SetMove( float x, float y, int gait );
void Port_SetLook( float x, float y );			// degrees per second
bool Port_IsPaused();							// by the app; engine thread
void Port_Pause( bool on );						// engine thread
std::string Port_Text( const char *s );			// translated, with the letters where the game's language usually has them; engine thread

// phonemenu.cpp: the app's own menu
int Port_UpdateMenu();							// engine thread, once per input poll; the number of the current description
std::string Port_GetMenu();
void Port_Menu( const std::string &what, const std::string &with );
