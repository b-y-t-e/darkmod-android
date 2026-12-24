// The only port file that sees engine headers.
#include "precompiled.h"
#include "framework/Session_local.h"
#include "game/Game_local.h"
#include "android_port.h"

bool Port_InMenu() {
	return sessLocal.guiActive != nullptr || !sessLocal.mapSpawned;
}

bool Port_CanOpenMenu() {
	return !Port_InMenu() && !gameLocal.inCinematic;	// there Esc skips the scene instead
}

void Port_SetMenuCursor( float x, float y ) {
	if ( idUserInterface *gui = sessLocal.guiActive ) {
		gui->SetCursor( x * 640.0f, y * 480.0f );
		// a zero move makes the GUI refresh what is under the cursor
		sysEvent_t ev;
		memset( &ev, 0, sizeof( ev ) );
		ev.evType = SE_MOUSE;
		sessLocal.ProcessEvent( &ev );
	}
}
