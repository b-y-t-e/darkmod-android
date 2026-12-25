// The game's menus with a gamepad: they only know a mouse, so the pad moves its cursor, freely or from one button to the next.
#include "precompiled.h"
#include <vector>
#include "framework/KeyInput.h"
#include "framework/Session_local.h"
#include "renderer/tr_local.h"
#include "ui/DeviceContext.h"
#include "ui/Window.h"
#include "ui/UserInterfaceLocal.h"
#include "ui/BindWindow.h"
#include "ui/ChoiceWindow.h"
#include "ui/EditWindow.h"
#include "ui/ListWindow.h"
#include "ui/SliderWindow.h"
#include "android_port.h"
#include "reveal.h"

struct Visible { typedef idWinBool idWindow::*Type; friend Type Get( Visible ); };
template struct Reveal<Visible, &idWindow::visible>;
struct NoEvents { typedef idWinBool idWindow::*Type; friend Type Get( NoEvents ); };
template struct Reveal<NoEvents, &idWindow::noEvents>;
struct ActualX { typedef float idWindow::*Type; friend Type Get( ActualX ); };
template struct Reveal<ActualX, &idWindow::actualX>;
struct ActualY { typedef float idWindow::*Type; friend Type Get( ActualY ); };
template struct Reveal<ActualY, &idWindow::actualY>;
struct DrawRect { typedef idRectangle idWindow::*Type; friend Type Get( DrawRect ); };
template struct Reveal<DrawRect, &idWindow::drawRect>;
struct Scripts { typedef idGuiScriptList *( idWindow::*Type )[idWindow::SCRIPT_COUNT]; friend Type Get( Scripts ); };
template struct Reveal<Scripts, &idWindow::scripts>;
struct Scroller { typedef idSliderWindow *idListWindow::*Type; friend Type Get( Scroller ); };
template struct Reveal<Scroller, &idListWindow::scroller>;
struct Thumb { typedef idRectangle idSliderWindow::*Type; friend Type Get( Thumb ); };
template struct Reveal<Thumb, &idSliderWindow::thumbRect>;
struct StepSize { typedef float idSliderWindow::*Type; friend Type Get( StepSize ); };
template struct Reveal<StepSize, &idSliderWindow::stepSize>;

struct Box {
	float l, t, r, b;
	bool Has( float x, float y ) const { return x >= l && x < r && y >= t && y < b; }
};
struct Button { idWindow *window; Box box; };

// Everything a click would reach. Returns true when a message window was found: it is the only thing that can be used then.
static bool Collect( idWindow *parent, const Box &room, std::vector<Button> &out ) {
	for ( int i = 0; i < parent->GetChildCount(); i++ ) {
		idWindow *w = parent->GetChild( i );
		if ( !w || !( w->*Get( Visible() ) ) || w->*Get( NoEvents() ) ) continue;		// null: a plain picture or text
		const idRectangle &size = w->*Get( DrawRect() );
		const float x = w->*Get( ActualX() ), y = w->*Get( ActualY() );
		const Box box = { Max( room.l, x ), Max( room.t, y ), Min( room.r, x + size.w ), Min( room.b, y + size.h ) };
		if ( box.r - box.l < 2 || box.b - box.t < 2 ) continue;
		const bool alone = ( w->GetFlags() & WIN_MODAL ) != 0, list = dynamic_cast<idListWindow *>( w ) != nullptr;
		if ( alone ) out.clear();
		const bool plain = ( w->*Get( Scripts() ) )[idWindow::ON_ACTION] && ( box.r - box.l < 400 || box.b - box.t < 100 );		// a larger one is a background
		if ( list || plain || dynamic_cast<idSliderWindow *>( w ) || dynamic_cast<idChoiceWindow *>( w ) || dynamic_cast<idEditWindow *>( w ) || dynamic_cast<idBindWindow *>( w ) )
			out.push_back( { w, box } );
		if ( ( !list && Collect( w, box, out ) ) || alone ) return true;
	}
	return false;
}

static void Press( idUserInterface *gui, idWindow *w, int key ) {
	static_cast<idUserInterfaceLocal *>( gui )->GetDesktop()->SetFocus( w, false );
	sysEvent_t ev;
	memset( &ev, 0, sizeof( ev ) );
	ev.evType = SE_KEY;
	ev.evValue = key;
	for ( ev.evValue2 = 1; ev.evValue2 >= 0; ev.evValue2-- ) sessLocal.ProcessEvent( &ev );
}

static bool Scroll( idUserInterface *gui, idWindow *w, int dy ) {
	idListWindow *list = dynamic_cast<idListWindow *>( w );
	idSliderWindow *bar = list ? list->*Get( Scroller() ) : nullptr;
	if ( !bar || ( dy < 0 ? bar->GetValue() <= bar->GetLow() : bar->GetValue() >= bar->GetHigh() ) ) return false;
	Press( gui, w, dy < 0 ? K_UPARROW : K_DOWNARROW );
	return true;
}

static std::vector<Button> Buttons( idUserInterface *gui ) {
	std::vector<Button> all;
	if ( idWindow *desktop = static_cast<idUserInterfaceLocal *>( gui )->GetDesktop() ) Collect( desktop, { 0, 0, 640, 480 }, all );
	return all;
}
static const Button *Under( const std::vector<Button> &all, float x, float y ) {
	const Button *best = nullptr;
	for ( const Button &b : all ) if ( b.box.Has( x, y ) && ( !best || ( b.box.r - b.box.l ) * ( b.box.b - b.box.t ) <= ( best->box.r - best->box.l ) * ( best->box.b - best->box.t ) ) ) best = &b;
	return best;
}

bool Menu_Dialog( idUserInterface *gui ) {
	idWindow *desktop = static_cast<idUserInterfaceLocal *>( gui )->GetDesktop();
	std::vector<Button> all;
	return desktop && Collect( desktop, { 0, 0, 640, 480 }, all );
}

void Menu_Move( float dx, float dy ) {
	idUserInterface *gui = sessLocal.guiActive;
	const float wide = 480.0f * glConfig.vidWidth / Max( 1, glConfig.vidHeight );
	Port_SetMenuCursor( idMath::ClampFloat( 0, 1, gui->CursorX() / 640 + dx * 480 / wide ), idMath::ClampFloat( 0, 1, gui->CursorY() / 480 + dy ) );
}

// The place of a slider where a click leaves it as it is, see idSliderWindow::RouteMouseCoords().
static float ThumbX( idSliderWindow *s, const Box &box ) {
	const float range = s->GetHigh() - s->GetLow(), thumb = ( s->*Get( Thumb() ) ).w;
	return range <= 0 ? ( box.l + box.r ) / 2 : box.l + thumb + ( s->GetValue() - s->GetLow() ) / range * ( box.r - box.l - 2 * thumb );
}

void Menu_Step( int dx, int dy ) {
	idUserInterface *gui = sessLocal.guiActive;
	const float x = gui->CursorX(), y = gui->CursorY();
	const std::vector<Button> all = Buttons( gui );
	const Button *here = Under( all, x, y );
	if ( here && dx ) {
		idSliderWindow *slider = dynamic_cast<idSliderWindow *>( here->window );
		if ( slider && ( dx < 0 ? slider->GetValue() > slider->GetLow() : slider->GetValue() < slider->GetHigh() ) ) {
			const float to = slider->GetValue() + dx * slider->*Get( StepSize() );
			if ( to >= slider->GetLow() && to <= slider->GetHigh() ) Press( gui, slider, dx < 0 ? K_LEFTARROW : K_RIGHTARROW );
			else {		// the arrow keys would go past the end, a click there does not
				Port_SetMenuCursor( ( dx < 0 ? here->box.l : here->box.r - 1 ) / 640, y / 480 );
				Press( gui, slider, K_MOUSE1 );
			}
			return Port_SetMenuCursor( ThumbX( slider, here->box ) / 640, y / 480 );
		}
	}
	if ( here && dy && dynamic_cast<idListWindow *>( here->window ) ) {
		const float to = y + dy * here->window->GetMaxCharHeight();
		if ( here->box.Has( x, to ) ) return Port_SetMenuCursor( x / 640, to / 480 );
		if ( Scroll( gui, here->window, dy ) ) return;
	}
	const Button *best = nullptr;
	float least = 1e9f;
	for ( const Button &b : all ) {
		const float cx = ( b.box.l + b.box.r ) / 2, cy = ( b.box.t + b.box.b ) / 2;
		const float along = dx ? ( cx - x ) * dx : ( cy - y ) * dy;
		const float aside = dx ? Max( 0.0f, Max( b.box.t - y, y - b.box.b ) ) : Max( 0.0f, Max( b.box.l - x, x - b.box.r ) );
		if ( &b == here || along < 4 || along + 3 * aside >= least ) continue;
		least = along + 3 * aside;
		best = &b;
	}
	if ( !best ) return;
	idSliderWindow *slider = dynamic_cast<idSliderWindow *>( best->window );
	const bool list = dynamic_cast<idListWindow *>( best->window ) != nullptr;
	const float row = list ? best->window->GetMaxCharHeight() / 2 : 0;
	Port_SetMenuCursor( ( slider ? ThumbX( slider, best->box ) : ( best->box.l + best->box.r ) / 2 ) / 640, ( !list ? ( best->box.t + best->box.b ) / 2 : dy < 0 ? best->box.b - row : best->box.t + row ) / 480 );
}

void Menu_Scroll( int dy ) {
	idUserInterface *gui = sessLocal.guiActive;
	const std::vector<Button> all = Buttons( gui );
	const Button *here = Under( all, gui->CursorX(), gui->CursorY() );
	if ( here && Scroll( gui, here->window, dy ) ) return;
	for ( const Button &b : all ) if ( Scroll( gui, b.window, dy ) ) return;
}
