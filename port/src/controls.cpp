// The game's side of the app's own controls: what makes sense right now, what is in the bag, and the actions.
// Everything here runs on the engine thread, from glfwPollEvents(); only the Port_ getters are called by the app.
#include "precompiled.h"
#include <map>
#include <mutex>
#include <set>
#include <string>
#include "framework/KeyInput.h"
#include "framework/Session_local.h"
#include "game/Game_local.h"
#include "game/AFEntity.h"
#include "game/BinaryFrobMover.h"
#include "game/FrobButton.h"
#include "game/FrobDoor.h"
#include "game/FrobHandle.h"
#include "game/FrobLever.h"
#include "game/FrobLock.h"
#include "game/Grabber.h"
#include "game/Inventory/Inventory.h"
#include "game/Inventory/WeaponItem.h"
#include "game/Light.h"
#include "game/MultiStateMoverButton.h"
#include "game/PickableLock.h"
#include "game/Projectile.h"
#include "game/ai/AI.h"
#include "renderer/resources/Image.h"
#include "renderer/tr_local.h"
#include "sys/posix/posix_public.h"
#include "ui/DeviceContext.h"
#include "ui/EditWindow.h"
#include "ui/Window.h"
#include "ui/SimpleWindow.h"
#include "ui/UserInterfaceLocal.h"
#include "android_port.h"
#include "controls.h"
#include "glfw_input.h"
#include "reveal.h"

struct LockHot { typedef bool ( PickableLock::*Type )(); friend Type Get( LockHot ); };
template struct Reveal<LockHot, &PickableLock::LockpickHotspotActive>;
struct LockOfFrobLock { typedef PickableLock *CFrobLock::*Type; friend Type Get( LockOfFrobLock ); };
template struct Reveal<LockOfFrobLock, &CFrobLock::m_Lock>;
struct GuiInView { typedef idUserInterface *( idPlayer::*Type )(); friend Type Get( GuiInView ); };
template struct Reveal<GuiInView, &idPlayer::ActiveGui>;
struct LockOfMine { typedef PickableLock *idProjectile::*Type; friend Type Get( LockOfMine ); };
template struct Reveal<LockOfMine, &idProjectile::m_Lock>;
struct WindingUp { typedef bool CGrabber::*Type; friend Type Get( WindingUp ); };
template struct Reveal<WindingUp, &CGrabber::m_bAttackPressed>;
struct Overlays { typedef COverlaySys idEntity::*Type; friend Type Get( Overlays ); };
template struct Reveal<Overlays, &idEntity::m_overlays>;
// the type of this one is private too
static bool WrongPick( PickableLock *lock );
template<auto State, auto Wrong> struct RevealWrongPick { friend bool WrongPick( PickableLock *lock ) { return lock->*State == Wrong; } };
template struct RevealWrongPick<&PickableLock::m_LockpickState, PickableLock::WRONG_LOCKPICK_SOUND>;

static std::mutex stateLock;
static int shared[GS_COUNT];
static std::string sharedBag;

static int state[GS_COUNT];
static std::string bag;
static idUserInterface *pauseGui;
static float moveX, moveY, lookX, lookY;
static int gait;				// 0 creep, 1 walk, 2 run
static bool ownLayout, leftHanded, slowed;
static int leanWanted, leanNow, leanSince;

static idPlayer *Player() {
	return sessLocal.mapSpawned && !sessLocal.insideExecuteMapChange ? gameLocal.GetLocalPlayer() : nullptr;
}
static idPhysics_Player *Body( idPlayer *p ) { return static_cast<idPhysics_Player *>( p->GetPlayerPhysics() ); }

// ------------------------------------------------------------ pause: an empty in-game GUI stops the game and leaves the picture

static bool Paused() { return pauseGui && sessLocal.guiActive == pauseGui; }
static bool NoSave() { return !gameLocal.PlayerReady() || gameLocal.savegamesDisallowed() || gameLocal.quicksavesDisallowed(); }
static bool InMenu() { return !sessLocal.mapSpawned || ( sessLocal.guiActive && !Paused() ); }
static bool CanOpenMenu() { return !InMenu() && !gameLocal.inCinematic; }	// there Esc skips the scene instead

static void SetPaused( bool on ) {
	if ( on == Paused() || ( on && !CanOpenMenu() ) ) return;
	if ( !on ) {
		sessLocal.ExitMenu();
		usercmdGen->InhibitUsercmd( INHIBIT_SESSION, false );		// or the first tic would run as if every button had been let go
		gameLocal.m_GamePlayTimer.Start();
		return;
	}
	if ( !pauseGui ) {
		pauseGui = uiManager->Alloc();
		pauseGui->SetStateBool( "gameDraw", true );
	}
	gameLocal.GetLocalPlayer()->HandleESC();		// an arrow or a blow let go during the pause would come after it, so the engine puts the weapon away
	gameLocal.m_Grabber->*Get( WindingUp() ) = false;	// and a thing about to be thrown stays in the hands
	gameLocal.m_GamePlayTimer.Stop();
	sessLocal.sw->Pause();
	soundSystem->SetPlayingSoundWorld( nullptr );
	sessLocal.guiActive = pauseGui;
}

bool Port_IsPaused() { return Paused(); }
void Port_Pause( bool on ) { SetPaused( on ); }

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

// ------------------------------------------------------------ held actions go through the keys the player has bound

static int heldKey[HOLD_COUNT];
enum { BUTTON_HOLD = 2000, BUTTON_ITEM = BUTTON_HOLD + HOLD_COUNT, BUTTON_DIVE };		// for Port_PostButton, after the keys and the mouse

static void HoldKey( int what, bool down ) {
	static const struct { int action; const char *name; } keys[HOLD_COUNT] = {
		{ UB_ATTACK, "_attack" }, { UB_PARRY_MANIPULATE, "_parry" }, { UB_UP, "_jump" }, { UB_CROUCH, "_crouch" }, { UB_FROB, "_frob" },
		{ UB_SPEED, "_speed" }, { UB_FORWARD, "_forward" }, { UB_BACK, "_back" }, { UB_MOVELEFT, "_moveLeft" }, { UB_MOVERIGHT, "_moveRight" } };
	if ( what < 0 || what >= HOLD_COUNT || down == ( heldKey[what] != 0 ) ) return;
	if ( down ) {
		int key = 0;
		for ( int k = 1; k < K_LAST_KEY && !key; k++ )
			if ( idKeyInput::GetUsercmdAction( k ) == keys[what].action ) key = k;
		if ( !key ) {
			key = K_AUX1 + what;
			idKeyInput::SetBinding( key, keys[what].name );
		}
		heldKey[what] = key;
	}
	Posix_AddKeyboardPollEvent( heldKey[what], down );
	if ( !down ) heldKey[what] = 0;
}
void Port_Hold( int what, bool down ) {
	Port_PostButton( BUTTON_HOLD + what, down, [=] { HoldKey( what, down ); } );
}

// The bow is lowered by blocking while it is drawn. Its script has to see that before the attack button is let go, so the time
// is the game's: it does not pass while the engine stands still.
static int calledOff;			// when that began, 0 when it is not going on
static void CallOff() {
	if ( !heldKey[HOLD_ATTACK] ) return;
	HoldKey( HOLD_BLOCK, true );
	calledOff = gameLocal.time;
}
static void FinishCallOff( bool playing ) {
	if ( !calledOff ) return;
	const int ms = gameLocal.time - calledOff;
	const bool over = !playing || ms < 0;		// a menu was opened, or a save was loaded
	if ( over || ms >= 120 ) HoldKey( HOLD_ATTACK, false );
	if ( !over && ms < 200 ) return;
	HoldKey( HOLD_BLOCK, false );
	calledOff = 0;
}

void Port_SetMove( float x, float y, int newGait ) { Port_Post( [=] { moveX = x; moveY = y; gait = newGait; } ); }
void Port_SetLook( float x, float y ) { Port_Post( [=] { lookX = x; lookY = y; } ); }

static void Steer( idPlayer *p ) {
	static int last;
	const int now = Sys_Milliseconds(), ms = Min( now - last, 100 );
	last = now;
	if ( p && ( lookX || lookY ) )		// degrees per second; the engine turns 0.022 degrees per unit of its mouse sensitivity
		Input_MouseMove( lookX * ms * 0.001f / 0.11f, lookY * ms * 0.001f / 0.11f );
	const bool moving = p && ( moveX || moveY );
	// both sticks would choose the direction of a blow, so while it is being chosen walk with keys
	const bool keys = moving && p->m_MouseGesture.bActive;
	HoldKey( HOLD_FORWARD, keys && moveY < -0.35f );
	HoldKey( HOLD_BACK, keys && moveY > 0.35f );
	HoldKey( HOLD_LEFT, keys && moveX < -0.35f );
	HoldKey( HOLD_RIGHT, keys && moveX > 0.35f );
	HoldKey( HOLD_RUN, moving && gait == 2 );
	static bool used, creeping;
	if ( moving || used ) {
		Input_PadAxis( 0, moving && !keys ? moveX : 0 );
		Input_PadAxis( 1, moving && !keys ? moveY : 0 );
	}
	used = moving;
	if ( p && ( moving || creeping ) ) p->m_CreepIntent = creeping = moving && gait == 0;
}

// ------------------------------------------------------------ the bag

static std::map<int, std::weak_ptr<CInventoryItem>> items;
static int usedItem, usedSince;		// the lockpick or key whose button is held

static CInventoryItemPtr Item( int id ) {
	auto i = items.find( id );
	return i == items.end() ? nullptr : i->second.lock();
}
static int IdOf( const CInventoryItemPtr &item ) {
	static int last;
	for ( auto i = items.begin(); i != items.end(); ) {
		CInventoryItemPtr known = i->second.lock();
		if ( known == item ) return i->first;
		if ( known ) ++i; else i = items.erase( i );
	}
	items[++last] = item;
	return last;
}

// The game shows other characters than Latin-1 with a font of its own; strings/LANGUAGE.map says which moved where. This moves them back.
std::string Port_Text( const char *s ) {
	static idStr language;
	static byte original[256];
	if ( language != cvarSystem->GetCVarString( "sys_lang" ) ) {
		language = cvarSystem->GetCVarString( "sys_lang" );
		for ( int i = 0; i < 256; i++ ) original[i] = i;
		char *map = nullptr;
		if ( fileSystem->ReadFile( "strings/" + language + ".map", (void **)&map ) > 0 && map ) {
			idLexer src( LEXFL_NOFATALERRORS | LEXFL_NOERRORS | LEXFL_NOWARNINGS );
			src.LoadMemory( map, strlen( map ), "map" );
			idToken from, to;
			src.ReadToken( &from );		// {
			while ( src.ReadToken( &from ) && from != "}" && src.ReadToken( &to ) ) original[to.GetIntValue() & 255] = from.GetIntValue();
			src.FreeSource();
			fileSystem->FreeFile( map );
		}
	}
	std::string out;
	for ( const char *t = common->Translate( s ); *t; t++ ) out += (byte)*t < 32 ? ' ' : (char)original[(byte)*t];
	return out;
}
static std::string Icon( const char *s ) {
	idStr name = s;
	name.StripTrailingWhitespace();
	return name.c_str();
}

static bool Is( const CInventoryItemPtr &item, const char *category ) { return item->Category() && item->Category()->GetName() == category; }
static const char *const NO_ICON = "guis/assets/hud/inventory_icons/relic_box_icon";
static const char *const KEYS = "#str_02392", *const LOCKPICKS = "#str_02389", *const POTIONS = "#str_02393", *const READABLES = "#str_02391", *const MAPS = "#str_02390";

template<class Fn> static void EachItem( idPlayer *p, Fn fn ) {
	CInventory *inventory = p->Inventory().get();
	for ( int c = 0; inventory && c < inventory->GetNumCategories(); c++ ) {
		CInventoryCategoryPtr category = inventory->GetCategory( c );
		for ( int i = 0; category && i < category->GetNumItems(); i++ )
			if ( CInventoryItemPtr item = category->GetItem( i ) ) fn( item );
	}
}

static bool Lit( idEntity *e ) {
	for ( idEntity *t = e->GetTeamMaster() ? e->GetTeamMaster() : e; t; t = t->GetNextTeamEntity() )
		if ( t->IsType( idLight::Type ) && ( t == e || t->IsBoundTo( e ) ) && static_cast<idLight *>( t )->GetLightLevel() > 0 ) return true;
	return false;
}

static idEntity *InHands( int &kind ) {
	kind = HELD_NONE;
	CGrabber *g = gameLocal.m_Grabber;
	if ( !g ) return nullptr;
	if ( idEntity *e = g->GetShouldered() ) { kind = HELD_BODY; return e; }
	idEntity *const used = g->GetEquipped(), *e = used ? used : g->GetSelected();
	if ( !e ) return nullptr;
	const idDict &args = e->spawnArgs;
	const idStr script = args.GetString( "equip_action_script" );
	if ( used && args.GetBool( "equip_in_world" ) ) kind = HELD_EQUIPPED;
	else if ( !args.GetBool( "equippable" ) ) kind = HELD_OBJECT;
	else if ( script == "eat_it" ) kind = used || !idStr::Icmp( args.GetString( "model" ), args.GetString( "model_eaten" ) ) ? HELD_OBJECT : HELD_FOOD;	// nothing is eaten twice
	else if ( script.Icmpn( "frob_light", 10 ) ) kind = HELD_USABLE;
	else kind = Lit( e ) ? HELD_LIGHT : script == "frob_light_holder_ext" ? HELD_OBJECT : HELD_UNLIT;
	return e;
}

// The engine turns only rigid things, so not a body that is being dragged.
static bool CanTurnHeld() {
	idEntity *held = gameLocal.m_Grabber->GetSelected();
	return held && !held->IsType( idAFEntity_Base::Type );
}

// The compass is drawn by the game where the app has its buttons; the other corner is free.
static void PlaceCompass( idPlayer *p, const CInventoryItemPtr &item ) {
	idUserInterface *gui = p->GetOverlay( item->GetOverlay() );
	if ( !gui || idStr::Icmp( gui->Name(), "guis/playertools/compass.gui" ) ) return;
	idWindow *window = static_cast<idUserInterfaceLocal *>( gui )->GetDesktop();
	idWinVar *rect = window ? window->GetWinVarByName( "rect", nullptr, nullptr ) : nullptr;
	if ( !rect ) return;
	rect->SetEval( false );		// or the GUI puts its own value back every frame
	rect->Set( ownLayout && !leftHanded ? "0,290,140,180" : "500,290,140,180" );
}

// one line per thing, fields separated by tabs
static void DescribeBag( idPlayer *p ) {
	const CInventoryItemPtr chosen = p->InventoryCursor() ? p->InventoryCursor()->GetCurrentItem() : nullptr;
	std::string out = std::string( "C\t" ) + cvarSystem->GetCVarString( "sys_lang" ) + "\n";
	EachItem( p, [&]( const CInventoryItemPtr &item ) {
		idEntity *e = item->GetItemEntity();
		if ( item->GetType() != CInventoryItem::IT_ITEM || !e || item->GetCount() < 1 ) return;
		if ( item->HasHUD() ) PlaceCompass( p, item );
		const bool lantern = e->spawnArgs.GetString( "inv_icon_on" )[0] != 0, throwing = e->scriptObject.GetFunction( "inventoryUseKeyRelease" ) != nullptr;
		const bool book = Is( item, READABLES ) || Is( item, MAPS );
		const bool on = lantern ? item->GetIcon() == e->spawnArgs.GetString( "inv_icon_on" ) : item->HasHUD() && item == chosen;
		const int group = Is( item, POTIONS ) ? 1 : Is( item, KEYS ) ? 2 : book ? 3 : 0;
		const int flags = ( item->IsDroppable() ? 1 : 0 ) | ( throwing ? 2 : 0 ) | ( on ? 4 : 0 ) | ( Is( item, LOCKPICKS ) ? 8 : 0 )
			| ( !idStr::Icmp( item->GetName(), "#str_02396" ) ? 16 : 0 ) | ( lantern ? 32 : 0 )
			| ( e->spawnArgs.GetString( "lockpick_type" )[0] == 's' ? 64 : 0 );
		out += va( "I\t%d\t%d\t%d\t%d\t", IdOf( item ), group, flags, item->IsStackable() ? item->GetCount() : -1 );
		std::string icon = Icon( item->GetIcon() );
		if ( icon.empty() ) icon = group == 2 ? "guis/assets/hud/inventory_icons/key_plain_iron" : book ? "guis/assets/hud/inventory_icons/paper_icon" : NO_ICON;
		out += icon + "\t" + Port_Text( item->GetName() ) + "\t" + Port_Text( item->GetName().c_str() + ( item->GetName()[0] == '#' ) ) + "\n";
	} );
	if ( p->m_WeaponCursor && p->m_WeaponCursor->GetCurrentCategory() ) {
		CInventoryCategoryPtr weapons = p->m_WeaponCursor->GetCurrentCategory();
		for ( int i = 0; i < weapons->GetNumItems(); i++ ) {
			auto w = std::dynamic_pointer_cast<CInventoryWeaponItem>( weapons->GetItem( i ) );
			if ( !w || w->GetWeaponIndex() == 0 ) continue;
			const int ammo = !w->IsEnabled() ? 0 : w->NeedsAmmo() ? w->GetAmmo() : -1;		// -1: needs none
			out += va( "W\t%d\t%d\t%s\t", w->GetWeaponIndex(), ammo, w->GetWeaponName().c_str() );
			out += Icon( w->GetIcon() ) + "\t" + Port_Text( w->GetName() ) + "\n";
		}
	}
	int gold = 0, jewels = 0, goods = 0;
	const int loot = p->Inventory()->GetLoot( gold, jewels, goods );
	out += va( "L\t%d\n", loot );
	int kind;
	if ( idEntity *e = InHands( kind ) )
		out += "H\t" + Icon( e->spawnArgs.GetString( "inv_icon" ) ) + "\t" + Port_Text( e->spawnArgs.GetString( "inv_name" ) ) + "\n";
	if ( out == bag ) return;
	bag = out;
	state[GS_BAG]++;
}

// ------------------------------------------------------------ what is under the crosshair

static bool HasPick( idPlayer *p ) {
	bool found = false;
	EachItem( p, [&]( const CInventoryItemPtr &item ) { found |= Is( item, LOCKPICKS ); } );
	return found;
}

static int LockKind( idPlayer *p, idEntity *e, PickableLock *lock, bool pickable, float slack = 0 ) {
	if ( p->GetImmobilization() & EIM_ITEM_USE ) return FROB_LOCKED;
	const float distance = p->m_FrobTrace.fraction * g_Global.m_MaxFrobDistance - slack;
	CInventoryItemPtr key, pick;
	EachItem( p, [&]( const CInventoryItemPtr &item ) {
		if ( Is( item, KEYS ) && item->GetItemEntity() && e->m_UsedByName.FindIndex( item->GetItemEntity()->name ) >= 0 ) key = item;
		if ( Is( item, LOCKPICKS ) ) pick = item;
	} );
	if ( key ) {
		state[GS_FROB_ITEM] = IdOf( key );
		return distance > key->GetFrobDistanceCap() ? FROB_CLOSER : FROB_KEY;
	}
	if ( !pick || !pickable ) return FROB_LOCKED;
	if ( lock ) state[GS_PICK] = ( lock->*Get( LockHot() ) )() ? 1 : WrongPick( lock ) ? 2 : 0;
	return distance > pick->GetFrobDistanceCap() ? FROB_CLOSER : FROB_PICK;
}

// a handle or a keyhole stands for its door, a head for its body
static idEntity *WholeThing( idEntity *part ) {
	for ( int i = 0; i < 4; i++ ) {
		idEntity *master = part->IsType( CFrobHandle::Type ) ? static_cast<CFrobHandle *>( part )->GetFrobMaster() : part->GetFrobMaster();
		if ( !master || master == part ) break;
		part = master;
	}
	idEntity *body = part->IsType( idAFAttachment::Type ) ? static_cast<idAFAttachment *>( part )->GetBindMaster() : nullptr;
	return body ? body : part;
}

// A number for the highlighted thing, 0 for none: a button does its work only on the thing it was pressed for.
static int FrobTarget( idPlayer *p ) {
	idEntity *e = p->m_FrobEntity.GetEntity();
	return e ? gameLocal.GetSpawnId( WholeThing( e ) ) : 0;
}

static int FrobKind( idPlayer *p, idEntity *e ) {
	e = WholeThing( e );
	if ( e->IsType( CFrobDoor::Type ) ) {
		CFrobDoor *door = static_cast<CFrobDoor *>( e );
		if ( door->IsLocked() ) return LockKind( p, door, door->GetLock(), door->IsPickable() );
		return door->IsOpen() ? FROB_CLOSE : FROB_OPEN;
	}
	if ( e->IsType( CFrobLock::Type ) ) {
		CFrobLock *lock = static_cast<CFrobLock *>( e );
		return lock->IsLocked() ? LockKind( p, lock, lock->*Get( LockOfFrobLock() ), lock->IsPickable() ) : FROB_OPEN;
	}
	if ( e->IsType( CBinaryFrobMover::Type ) ) {		// levers and buttons too
		CBinaryFrobMover *mover = static_cast<CBinaryFrobMover *>( e );
		if ( mover->IsLocked() ) return LockKind( p, mover, mover->GetLock(), mover->IsPickable() );
	}
	if ( e->IsType( idProjectile::Type ) )		// an armed mine; the engine has already checked how far it is
		if ( PickableLock *lock = static_cast<idProjectile *>( e )->*Get( LockOfMine() ) )
			if ( lock->IsLocked() ) return LockKind( p, e, lock, lock->IsPickable(), 1000 );
	if ( e->IsType( CFrobLever::Type ) ) return FROB_PULL;
	if ( e->IsType( CFrobButton::Type ) || e->IsType( CMultiStateMoverButton::Type ) ) return FROB_PRESS;
	if ( e->IsType( CBinaryFrobMover::Type ) ) return static_cast<CBinaryFrobMover *>( e )->IsOpen() ? FROB_CLOSE : FROB_OPEN;

	const char *script = e->spawnArgs.GetString( "frob_action_script" );
	if ( e->spawnArgs.GetBool( "is_immobile_readable" ) ) return FROB_READ;
	if ( e->IsType( idAFEntity_Base::Type ) ) {
		if ( e->IsType( idAI::Type ) && e->health > 0 && !static_cast<idAI *>( e )->IsKnockedOut() ) return FROB_USE;
		return e->spawnArgs.GetBool( "shoulderable" ) ? FROB_BODY : FROB_TAKE;
	}
	if ( !idStr::Icmpn( script, "frob_light", 10 ) || e->IsType( idLight::Type ) ) return Lit( e ) ? FROB_SNUFF : FROB_LIGHT;
	const idDict &args = e->spawnArgs;
	if ( args.GetString( "inv_name" )[0] || args.GetInt( "inv_loot_value" ) || !idStr::Icmp( script, "frob_loot" ) || args.MatchPrefix( "inv_ammo" ) || args.MatchPrefix( "inv_weapon" ) )
		return FROB_TAKE;
	CInventoryItemPtr tool;
	EachItem( p, [&]( const CInventoryItemPtr &item ) { if ( !tool && item->GetItemEntity() && e->idEntity::CanBeUsedByItem( item, false ) ) tool = item; } );
	if ( tool ) {
		state[GS_FROB_ITEM] = IdOf( tool );
		return FROB_ITEM;
	}
	if ( ( e->IsType( idMoveable::Type ) || e->IsType( idMoveableItem::Type ) ) && args.GetBool( "grabable", "1" ) ) return FROB_TAKE;
	return FROB_USE;
}

// where the highlighted thing is on the screen, in 1/10000 of its size
static void FrobRect( idPlayer *p, idEntity *e ) {
	const renderView_t *view = p->GetRenderView();
	if ( !view || view->fov_x <= 0 || view->fov_y <= 0 ) return;
	const idBounds box = e->GetPhysics()->GetAbsBounds();
	const idMat3 toView = view->viewaxis.Transpose();
	const float tx = idMath::Tan( DEG2RAD( view->fov_x * 0.5f ) ), ty = idMath::Tan( DEG2RAD( view->fov_y * 0.5f ) );
	float l = 1, t = 1, r = 0, b = 0;
	for ( int i = 0; i < 8; i++ ) {
		const idVec3 corner( box[i & 1].x, box[i >> 1 & 1].y, box[i >> 2].z );
		const idVec3 d = ( corner - view->vieworg ) * toView;
		const float depth = Max( d.x, 4.0f ), x = 0.5f - d.y / ( depth * tx ) * 0.5f, y = 0.5f - d.z / ( depth * ty ) * 0.5f;
		l = Min( l, x ); r = Max( r, x ); t = Min( t, y ); b = Max( b, y );
	}
	const float edges[] = { l, t, r, b };
	for ( int i = 0; i < 4; i++ ) state[GS_LEFT + i] = (int)( idMath::ClampFloat( 0, 1, edges[i] ) * 10000 );
}

// The engine lowers every weapon on ropes and ladders and while pushing something, and the bow also in water.
static bool MayAttack( idPlayer *p ) {
	const int forbidden = p->GetImmobilization();
	const CInventoryWeaponItemPtr weapon = p->GetCurrentWeaponItem();
	const bool ranged = weapon && weapon->NeedsAmmo();
	return !( forbidden & ( ranged ? EIM_ATTACK | EIM_ATTACK_RANGED : EIM_ATTACK ) );
}

// the same test the engine uses to lift the blackjack
static bool CanKnockOut( idPlayer *p ) {
	idWeapon *w = p->weapon.GetEntity();
	if ( !w || !w->canKnockout() ) return false;
	trace_t tr;
	idBounds box( vec3_origin );
	box.ExpandSelf( w->getKOBoxSize() );
	const idVec3 start = p->firstPersonViewOrigin;
	gameLocal.clip.TraceBounds( tr, start, start + p->firstPersonViewAxis[0] * w->getMeleeDistance(), box, MASK_SHOT_RENDERMODEL, p );
	idEntity *e = tr.fraction < 1.0f ? gameLocal.entities[tr.c.entityNum] : nullptr;
	if ( e && e->GetBindMaster() ) e = e->GetBindMaster();
	if ( !e || !e->IsType( idAI::Type ) ) return false;
	idAI *ai = static_cast<idAI *>( e );
	return ( ai->GetEyePosition() - tr.endpos ).Length() < w->getKnockoutRange()
		&& ai->TestKnockoutBlow( p, idVec3(), &tr, ai->GetDamageLocation( "head" ), 0, false );
}

// Would a jump climb on what is ahead? The first half of idPhysics_Player::PerformMantle().
struct Mantle : idPhysics_Player {
	static bool Possible( idPlayer *p ) {
		idPhysics_Player &body = *Body( p );
		if ( body.IsMantling() || body.GetWaterLevel() >= WATERLEVEL_HEAD || body.OnRope() || body.OnLadder() || ( p->GetImmobilization() & EIM_MANTLE ) ) return false;
		const bool carrying = p->IsShoulderingBody() || gameLocal.m_Grabber->GetSelected();
		if ( carrying && !cv_pm_mantle_while_carrying.GetBool() ) return false;
		idEntity *&target = body.*&Mantle::m_p_mantledEntity;
		int &targetId = body.*&Mantle::m_mantledEntityID;
		idEntity *const oldTarget = target;
		const int oldId = targetId;
		float up, along, reach;
		( body.*&Mantle::GetCurrentMantlingReachDistances )( up, along, reach );
		const idVec3 eye = p->GetEyePosition();
		trace_t tr;
		idVec3 end;
		( body.*&Mantle::MantleTargetTrace )( reach, eye, p->viewAngles.ToForward(), tr );
		bool possible = tr.fraction < 1.0f && ( body.*&Mantle::ComputeMantlePathForTarget )( up, along, eye, tr, end ) != EMantleable_No;
		const float height = ( end - body.GetOrigin() ) * -body.GetGravityNormal();
		if ( height <= 20.0f ) possible = false;		// lower things are just stepped on
		if ( carrying && ( height > cv_pm_mantle_maxShoulderingObstacleHeight.GetFloat() || ( eye - end ) * body.GetGravityNormal() > 0.0f ) ) possible = false;
		target = oldTarget;
		targetId = oldId;
		return possible;
	}
};

// 1 beside a wall, 2 at a closed door: places to lean from
static int WallNear( idPlayer *p ) {
	if ( Body( p )->GetWaterLevel() >= WATERLEVEL_WAIST || Body( p )->OnRope() || Body( p )->OnLadder() || ( p->GetImmobilization() & EIM_LEAN ) ) return 0;
	const idVec3 eye = p->GetEyePosition();
	int near = 0;
	for ( int yaw = -90; yaw <= 90; yaw += 45 ) {
		trace_t tr;
		const idVec3 dir = idAngles( 0, p->viewAngles.yaw + yaw, 0 ).ToForward();
		gameLocal.clip.TracePoint( tr, eye, eye + dir * ( yaw ? 40.0f : 52.0f ), MASK_SOLID, p );
		if ( tr.fraction >= 1.0f || idMath::Fabs( tr.c.normal.z ) > 0.5f ) continue;
		idEntity *e = gameLocal.entities[tr.c.entityNum];
		if ( !yaw && e && e->IsType( CFrobDoor::Type ) && !static_cast<CFrobDoor *>( e )->IsOpen() ) return 2;
		near = 1;
	}
	return near;
}

static void Lean( idPlayer *p ) {
	static const float yaw[] = { 0, 180, 0, 90 };		// none, left, right, forward
	idPhysics_Player *body = Body( p );
	if ( leanNow && !body->IsLeaning() && Sys_Milliseconds() - leanSince > 400 ) leanNow = leanWanted = 0;	// the game straightened the player up
	if ( leanNow == leanWanted ) return;
	if ( leanNow ) {
		body->UnLean( yaw[leanNow] );
		if ( leanWanted && body->IsLeaning() ) return;		// first back to the middle
		leanNow = 0;
	}
	if ( leanWanted ) {
		if ( body->IsLeaning() ) return;
		body->ToggleLean( yaw[leanWanted] );
		leanNow = leanWanted;
		leanSince = Sys_Milliseconds();
	}
}

// The engine highlights an armed mine only while a lockpick is the chosen item, so near one it is.
static void ReachMine( idPlayer *p ) {
	static std::weak_ptr<CInventoryItem> before;
	static bool reaching;
	static int next;
	const int now = Sys_Milliseconds();
	if ( now < next && now > next - 1000 ) return;
	next = now + 100;
	const idVec3 eye = p->GetEyePosition(), ahead = p->viewAngles.ToForward();
	idClip_EntityList around;
	bool mine = false;
	for ( int i = gameLocal.clip.EntitiesTouchingBounds( idBounds( eye ).Expand( 50.0f ), -1, around ) - 1; i >= 0; i-- ) {
		if ( !around[i] || !around[i]->IsType( idProjectile::Type ) ) continue;
		PickableLock *lock = static_cast<idProjectile *>( around[i] )->*Get( LockOfMine() );
		idVec3 way = around[i]->GetPhysics()->GetOrigin() - eye;
		way.Normalize();
		mine |= lock && lock->IsLocked() && way * ahead > 0.7f;
	}
	if ( mine == reaching ) return;
	const CInventoryCursorPtr &cursor = p->InventoryCursor();
	const CInventoryItemPtr chosen = cursor->GetCurrentItem();
	if ( mine ) {
		CInventoryItemPtr pick;
		EachItem( p, [&]( const CInventoryItemPtr &item ) { if ( Is( item, LOCKPICKS ) ) pick = item; } );
		if ( !pick ) return;
		before = chosen;
		cursor->SetCurrentItem( pick );
	} else if ( chosen && Is( chosen, LOCKPICKS ) ) cursor->SetCurrentItem( before.lock() );
	reaching = mine;
	if ( cursor->GetCurrentItem() != chosen ) p->OnInventorySelectionChanged( chosen );
}

// ------------------------------------------------------------ actions

static void UseItem( idPlayer *p, const CInventoryItemPtr &item ) {
	const CInventoryCursorPtr &cursor = p->InventoryCursor();
	if ( item->HasHUD() ) {				// the compass works while it is the chosen item
		CInventoryItemPtr old = cursor->GetCurrentItem();
		if ( old == item ) cursor->ClearItem(); else cursor->SetCurrentItem( item );
		p->OnInventorySelectionChanged( old );
		return;
	}
	p->UseInventoryItem( EPressed, item, 0, false );
	p->UseInventoryItem( EReleased, item, 0, false );
}

static void DropItem( idPlayer *p, const CInventoryItemPtr &item ) {
	if ( p->GetImmobilization() & EIM_ITEM_DROP ) return;
	CInventoryItemPtr old = p->InventoryCursor()->GetCurrentItem();
	p->InventoryCursor()->SetCurrentItem( item );
	p->OnInventorySelectionChanged( old );
	p->DropInventoryItem();
}

// The game's own icons, bars and light gem make room for the app's. The player's values come back with the original layout,
// and also while a menu is open, where they can be changed.
static idCVar android_savedSettings( "android_savedSettings", "", CVAR_SYSTEM | CVAR_ARCHIVE, "settings to put back when the app's own controls are switched off" );
static void Replace( bool on ) {
	static const char *const replaced[][2] = { { "gui_iconSize", "0" }, { "gui_barSize", "0" }, { "gui_lightgemSize", "2.4" }, { "tdm_hud_hide_lightgem", "1" },
		{ "in_padDeadZone", "0" }, { "in_toggleRun", "0" }, { "in_alwaysRun", "0" }, { "in_toggleZoom", "0" }, { "lock_readables", "1" } };	// a book lies in the middle of the screen, not where it was found
	idStr saved = android_savedSettings.GetString();
	if ( on ) {
		if ( saved.IsEmpty() ) {
			for ( auto &r : replaced ) {
				const idStr value = cvarSystem->GetCVarString( r[0] );
				saved += va( "%s %s ", r[0], value.IsEmpty() ? "0" : value.c_str() );
			}
			android_savedSettings.SetString( saved );
		}
		for ( auto &r : replaced ) {
			if ( !cvarSystem->Find( r[0] ) && idStr::Icmp( r[0], "lock_readables" ) ) common->Warning( "controls: the game has no setting %s any more", r[0] );	// that one belongs to scripts
			cvarSystem->SetCVarString( r[0], r[1] );
		}
		return;
	}
	idCmdArgs args;
	args.TokenizeString( saved, false );
	for ( int i = 0; i + 1 < args.Argc(); i += 2 ) cvarSystem->SetCVarString( args.Argv( i ), args.Argv( i + 1 ) );
	android_savedSettings.SetString( "" );
}
static void SetLayout( bool own ) {
	if ( ownLayout && !own ) {
		moveX = moveY = lookX = lookY = 0;
		Steer( Player() );
	}
	ownLayout = own;
	Replace( own && !InMenu() );
}

static void SetSlow( int percent ) {
	const bool slow = percent < 100;
	if ( slow == slowed ) return;
	slowed = slow;
	cvarSystem->SetCVarFloat( "timescale", slow ? percent * 0.01f : 1.0f );
}

static bool fallingOffRope;

static void LetGoOfRope( idPhysics_Player *body ) {
	if ( body->OnRope() ) body->RopeDetach();
	fallingOffRope = true;
}
// The engine lets him catch the same rope again after a tenth of a second, so that moment is put off until the fall is over.
static void KeepOffRope( idPhysics_Player *body ) {
	if ( !fallingOffRope ) return;
	fallingOffRope = !body->HasGroundContacts() && !body->OnRope() && body->GetWaterLevel() < WATERLEVEL_WAIST;
	if ( fallingOffRope ) body->SetNextAttachTime( gameLocal.time + 250 );
}

static void Close( idPlayer *p ) {
	if ( p->GetImmobilization( "readable" ) ) p->PerformImpulse( IMPULSE_FROB );
	else if ( p->GetImmobilization( "objectivesDisplay" ) ) p->ToggleObjectivesGUI();
	else if ( idEntity *map = p->m_ActiveInventoryMapEnt.GetEntity() )
		EachItem( p, [&]( const CInventoryItemPtr &item ) { if ( item->GetItemEntity() == map ) p->UseInventoryItem( EPressed, item, 0, false ); } );
}

struct WindowRect { typedef idWinRectangle idWindow::*Type; friend Type Get( WindowRect ); };
template struct Reveal<WindowRect, &idWindow::rect>;
struct WindowFont { typedef unsigned char idWindow::*Type; friend Type Get( WindowFont ); };
template struct Reveal<WindowFont, &idWindow::fontNum>;
struct SimpleRect { typedef idWinRectangle idSimpleWindow::*Type; friend Type Get( SimpleRect ); };
template struct Reveal<SimpleRect, &idSimpleWindow::rect>;
struct SimpleFont { typedef int idSimpleWindow::*Type; friend Type Get( SimpleFont ); };
template struct Reveal<SimpleFont, &idSimpleWindow::fontNum>;

static int subtitlesUp;		// how far above their usual place, in 1/1000 of the screen's height
static void Place( idWinRectangle &rect, float x, float y, float w ) {
	const idRectangle now = rect;
	if ( now.x == x && now.y == y && now.w == w ) return;
	rect = idRectangle( x, y, w, now.h );
	rect.SetEval( false );
}
// The game puts subtitles where the app has its buttons, and on a wide screen it stretches them to both sides.
void Port_PlaceSubtitles( idUserInterface *gui ) {
	idWindow *all = static_cast<idUserInterfaceLocal *>( gui )->GetDesktop();
	if ( !all ) return;
	Place( all->*Get( WindowRect() ), 0, -0.48f * subtitlesUp, 640 );
	const int w = Max( 1, glConfig.vidWidth ), h = Max( 1, glConfig.vidHeight );
	const float narrow = Min( 1.0f, 16.0f * h / ( 9.0f * w ) ), text = 330 * narrow;		// enough for 50 letters; the game breaks lines after 42
	const int font = narrow < 1 ? all->GetDC()->FindFont( va( "fonts/stone@aspect=%d:%d", w, h ) ) : -1;
	for ( int i = 0; i < 3; i++ ) {
		const drawWin_t box = all->FindChildByName( va( "InGameSubtitlesTextHolder%d", i ) ), line = all->FindChildByName( va( "InGameSubtitlesText%d", i ) );
		if ( !box.win || ( !line.win && !line.simp ) ) return;		// a later version of the game has others
		const float y = ( box.win->*Get( WindowRect() ) ).y();
		Place( box.win->*Get( WindowRect() ), 320 - text / 2, y, text + 10 );
		Place( line.win ? line.win->*Get( WindowRect() ) : line.simp->*Get( SimpleRect() ), 0, 0, text );
		if ( font >= 0 && line.win ) line.win->*Get( WindowFont() ) = font;
		if ( font >= 0 && line.simp ) line.simp->*Get( SimpleFont() ) = font;
	}
}

static void Do( int what, int a, int b ) {
	if ( what == ACT_SUBTITLES ) {
		subtitlesUp = a;
		return;
	}
	if ( what == ACT_LAYOUT ) {
		leftHanded = a == 2;
		SetLayout( a != 0 );
		if ( b ) {				// how the pad looks around in the original layout; the app does it itself in its own
			cvarSystem->SetCVarBool( "in_padInvertPitchAxis", b < 0 );
			cvarSystem->SetCVarFloat( "in_yawspeed", 1.4f * abs( b ) );
			cvarSystem->SetCVarFloat( "in_pitchspeed", 1.4f * abs( b ) );
		}
		return;
	}
	if ( what == ACT_SLOW ) return SetSlow( a );
	if ( what == ACT_MENU_MOVE || what == ACT_MENU_STEP || what == ACT_MENU_SCROLL ) {
		if ( !sessLocal.guiActive || Paused() ) return;
		if ( what == ACT_MENU_MOVE ) return Menu_Move( a / 1e5f, b / 1e5f );
		return what == ACT_MENU_STEP ? Menu_Step( a, b ) : Menu_Scroll( a );
	}
	idPlayer *p = Player();
	if ( !p ) return;
	const CInventoryItemPtr item = Item( a );
	switch ( a ? what == ACT_ITEM_UP ? what : -1 : what ) {		// a button let go counts always, also during a pause
		case ACT_LEAN: leanWanted = 0; return;
		case ACT_DIVE: p->m_CrouchIntent = false; return;
		case ACT_CALL_OFF: CallOff(); return;
		case ACT_ITEM_UP:
			if ( !usedItem || a != usedItem ) return;
			usedItem = 0;
			if ( item ) p->UseInventoryItem( EReleased, item, gameLocal.time - usedSince, false );
			return;
	}
	if ( InMenu() ) return;
	if ( what == ACT_PAUSE ) return SetPaused( a != 0 );
	if ( what == ACT_AWAY ) return SetPaused( true );
	if ( what == ACT_SAVE || what == ACT_LOAD || what == ACT_OBJECTIVES ) SetPaused( false );
	if ( Paused() ) return;
	switch ( what ) {
		case ACT_WEAPON: p->SelectWeapon( a, false ); break;
		case ACT_USE: if ( item ) UseItem( p, item ); break;
		case ACT_DROP_ITEM: if ( item ) DropItem( p, item ); break;
		case ACT_THROW: if ( item ) p->UseInventoryItem( EReleased, item, b, false ); break;
		case ACT_ITEM_DOWN:
			if ( !item || ( b && b != FrobTarget( p ) ) ) break;
			Do( ACT_ITEM_UP, usedItem, 0 );
			usedItem = a;
			usedSince = gameLocal.time;
			p->UseInventoryItem( EPressed, item, 0, false );
			break;
		case ACT_CROUCH: if ( !( p->GetImmobilization() & EIM_CROUCH ) ) p->m_CrouchIntent = !p->m_CrouchIntent; break;
		case ACT_DIVE: p->m_CrouchIntent = true; break;
		case ACT_LEAN: leanWanted = a & 3; break;
		case ACT_PAGE: p->PerformImpulse( a > 0 ? IMPULSE_WEAPON_NEXT : IMPULSE_WEAPON_PREV ); break;
		case ACT_KEEP: gameLocal.m_Grabber->*Get( WindingUp() ) = false; break;		// called off, nothing flies
		case ACT_DISTANCE: gameLocal.m_Grabber->IncrementDistance( a > 0 ); break;
		case ACT_CLOSE: Close( p ); break;
		case ACT_LET_GO: LetGoOfRope( Body( p ) ); break;
		case ACT_FROB: if ( a == FrobTarget( p ) ) HoldKey( HOLD_FROB, true ); break;		// or the engine would use the next thing, or drop the body on the shoulder
		case ACT_OBJECTIVES: p->ToggleObjectivesGUI(); break;
		case ACT_DROP: p->PerformImpulse( IMPULSE_INVENTORY_DROP ); break;
		case ACT_EQUIP: gameLocal.m_Grabber->ToggleEquip(); break;
		case ACT_SAVE: cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "savegame quick\n" ); break;
		case ACT_LOAD: cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "loadgame quick\n" ); break;
	}
}
// What the player asks for with one tap. The rest ends something or tells the game about the app, so it must never get lost.
static bool IsTap( int what, int a ) {
	switch ( what ) {
		case ACT_SLOW: case ACT_LAYOUT: case ACT_SUBTITLES: case ACT_AWAY: case ACT_KEEP: case ACT_MENU_MOVE: return false;
		case ACT_LEAN: return a != 0;
		default: return true;
	}
}
void Port_Do( int what, int a, int b ) {
	const auto work = [=] { Do( what, a, b ); };
	if ( what == ACT_ITEM_DOWN || what == ACT_ITEM_UP ) Port_PostButton( BUTTON_ITEM, what == ACT_ITEM_DOWN, work );
	else if ( what == ACT_DIVE ) Port_PostButton( BUTTON_DIVE, a != 0, work );
	else if ( what == ACT_FROB ) Port_PostButton( BUTTON_HOLD + HOLD_FROB, true, work );		// let go with Port_Hold()
	else if ( what == ACT_CALL_OFF ) Port_PostButton( BUTTON_HOLD + HOLD_ATTACK, false, work );
	else if ( IsTap( what, a ) ) Port_PostTap( work );
	else Port_Post( work );
}

// ------------------------------------------------------------ pictures of the game, for the buttons

static std::map<std::string, std::vector<int>> pictures;	// width, height, then ARGB pixels; empty while loading, one zero when there is none
static std::set<std::string> wanted;

static void LoadPicture() {
	std::string name;
	{
		std::lock_guard<std::mutex> l( stateLock );
		if ( wanted.empty() ) return;
		name = *wanted.begin();
	}
	idStr file = name.c_str();
	if ( const idMaterial *m = declManager->FindMaterial( file, false ) )
		if ( m->GetNumStages() > 0 && m->GetStage( 0 )->texture.image ) file = m->GetStage( 0 )->texture.image->imgName;
	byte *data = nullptr;
	int w = 0, h = 0;
	R_LoadImageProgram( file, &data, &w, &h, nullptr );
	if ( !data && name.find( "lightgem" ) == std::string::npos ) R_LoadImageProgram( NO_ICON, &data, &w, &h, nullptr );
	std::vector<int> out = { 0 };
	if ( data && w > 0 && h > 0 && w <= 2048 && h <= 2048 ) {
		out = { w, h };
		out.reserve( 2 + w * h );
		for ( const byte *c = data, *end = data + w * h * 4; c < end; c += 4 ) out.push_back( (int)( (unsigned)c[3] << 24 | c[0] << 16 | c[1] << 8 | c[2] ) );
	}
	if ( data ) R_StaticFree( data );
	std::lock_guard<std::mutex> l( stateLock );
	wanted.erase( name );
	pictures[name] = std::move( out );
}

bool Port_GetPicture( const std::string &name, std::vector<int> &out ) {
	std::lock_guard<std::mutex> l( stateLock );
	auto i = pictures.find( name );
	if ( i == pictures.end() ) {
		wanted.insert( name );
		return false;
	}
	out = std::move( i->second );
	pictures.erase( i );			// the app keeps its own copy
	return true;
}

// ------------------------------------------------------------ once per input poll

static int Pages( idPlayer *p ) {
	COverlaySys &overlays = p->*Get( Overlays() );
	int most = 0;
	for ( int h = OVERLAYS_INVALID_HANDLE; ( h = overlays.getNextOverlay( h ) ) != OVERLAYS_INVALID_HANDLE; )
		if ( idUserInterface *gui = p->GetOverlay( h ) ) most = Max( most, gui->State().GetInt( "numPages" ) );
	return most;
}

static void Look( idPlayer *p ) {
	static int nextSlow, wall, climbable, frame;
	if ( frame == com_frameTime && ( state[GS_FLAGS] & F_PLAY ) ) return;		// a slow phone runs several tics in one frame
	frame = com_frameTime;
	idPhysics_Player *body = Body( p );
	const int immobile = p->GetImmobilization(), now = Sys_Milliseconds();
	int f = F_PLAY;
	auto set = [&]( int flag, bool on ) { if ( on ) f |= flag; };
	set( F_PAUSED, Paused() );
	set( F_CINEMATIC, gameLocal.inCinematic );
	set( F_WAITING, p->m_WaitUntilReadyGuiHandle != OVERLAYS_INVALID_HANDLE );
	set( F_DEAD, p->health <= 0 );
	set( F_READABLE, p->GetImmobilization( "readable" ) != 0 );
	set( F_PAGES, ( f & F_READABLE ) && Pages( p ) > 1 );
	set( F_MAP, p->m_ActiveInventoryMapEnt.GetEntity() != nullptr );
	set( F_OBJECTIVES, p->GetImmobilization( "objectivesDisplay" ) != 0 );
	set( F_SPYGLASS, p->GetImmobilization( "spyglass" ) != 0 );
	set( F_CROUCHED, body->IsCrouching() || p->m_CrouchIntent );
	set( F_CLIMBING, body->OnRope() || body->OnLadder() );
	set( F_ROPE, body->OnRope() );
	set( F_SWIMMING, body->GetWaterLevel() >= WATERLEVEL_WAIST && !body->HasGroundContacts() );
	static idUserInterface *start;		// "press attack to start" stays for a moment after that
	idUserInterface *gui = ( p->*Get( GuiInView() ) )();
	if ( f & F_WAITING ) start = gui; else if ( gui != start ) start = nullptr;
	set( F_GUI, gui && gui != start );
	set( F_NO_WEAPONS, ( immobile & EIM_WEAPON_SELECT ) || gameLocal.world->spawnArgs.GetBool( "no_Weapons" ) );
	set( F_NO_ATTACK, !MayAttack( p ) );
	set( F_NO_TURN, !CanTurnHeld() );
	set( F_NO_ITEMS, immobile & EIM_ITEM_USE );
	set( F_NO_FROB, immobile & EIM_FROB );
	set( F_NO_HUD, !g_showHud.GetBool() );
	set( F_NO_SAVE, NoSave() );

	if ( now >= nextSlow || now < nextSlow - 1000 ) {		// dearer questions ten times a second
		nextSlow = now + 100;
		wall = WallNear( p );
		climbable = Mantle::Possible( p );
		DescribeBag( p );
	}
	set( F_CLIMBABLE, climbable );
	set( F_KNOCKOUT, CanKnockOut( p ) );
	state[GS_FLAGS] = f;
	state[GS_WALL] = wall;
	state[GS_LEAN] = leanNow;
	state[GS_HEALTH] = idMath::ClampInt( 0, 100, p->health );
	const int air = p->getAirTicks(), fullAir = pm_airTics.GetInteger();
	state[GS_AIR] = air < fullAir || body->GetWaterLevel() >= WATERLEVEL_HEAD ? idMath::ClampInt( 0, 100, air * 100 / Max( fullAir, 1 ) ) : -1;
	state[GS_LIGHT] = p->GetCurrentLightgemValue();
	const CInventoryWeaponItemPtr weapon = p->GetCurrentWeaponItem();
	state[GS_WEAPON] = weapon ? weapon->GetWeaponIndex() : 0;
	InHands( state[GS_HELD] );

	idEntity *e = p->m_FrobEntity.GetEntity();
	state[GS_FROB] = FROB_NONE;
	state[GS_FROB_ITEM] = state[GS_PICK] = state[GS_FROB_TARGET] = 0;
	if ( e && !e->IsHidden() && !( immobile & EIM_FROB ) && ( state[GS_HELD] == HELD_NONE || state[GS_HELD] == HELD_BODY ) ) {		// doors work with a body on the shoulder
		state[GS_FROB] = FrobKind( p, e );
		state[GS_FROB_TARGET] = FrobTarget( p );
		FrobRect( p, e );
	}
}

bool Port_Loading() { return sessLocal.insideExecuteMapChange; }
void Port_UpdateControls() {
	if ( !common->IsInitialized() ) return;
	LoadPicture();
	idPlayer *p = Player();
	const bool playing = p && !sessLocal.guiActive;
	static bool menu;
	if ( menu != InMenu() ) {
		menu = InMenu();
		if ( ownLayout ) Replace( !menu );
	}
	if ( ownLayout ) Steer( playing ? p : nullptr );
	FinishCallOff( playing );
	if ( playing ) {
		Lean( p );
		if ( ownLayout ) ReachMine( p );
		KeepOffRope( Body( p ) );
		if ( usedItem )
			if ( CInventoryItemPtr item = Item( usedItem ) ) p->UseInventoryItem( ERepeat, item, gameLocal.time - usedSince, false );
	} else if ( !Paused() ) {
		SetSlow( 100 );
		usedItem = leanWanted = 0;		// leanNow stays: from it Lean() knows, back in the mission, which way to straighten the player up
	}
	if ( p && !InMenu() ) Look( p );
	else {
		idWindow *field = sessLocal.guiActive ? static_cast<idUserInterfaceLocal *>( sessLocal.guiActive )->GetDesktop() : nullptr;
		if ( field ) field = field->GetFocusedChild();
		const bool typing = dynamic_cast<idEditWindow *>( field ) && field->Contains( sessLocal.guiActive->CursorX(), sessLocal.guiActive->CursorY() );
		state[GS_FLAGS] = F_MENU | ( p ? F_MISSION : 0 ) | ( p && NoSave() ? F_NO_SAVE : 0 ) | ( typing ? F_TYPING : 0 );
	}
	state[GS_MENU] = Port_UpdateMenu();
	std::lock_guard<std::mutex> l( stateLock );
	memcpy( shared, state, sizeof( shared ) );
	if ( sharedBag != bag ) sharedBag = bag;
}

void Port_GetState( int *out ) {
	std::lock_guard<std::mutex> l( stateLock );
	memcpy( out, shared, sizeof( shared ) );
	if ( Port_Loading() ) out[GS_FLAGS] |= F_LOADING;		// the engine thread is busy with it and tells nothing itself
}
std::string Port_GetBag() {
	std::lock_guard<std::mutex> l( stateLock );
	return sharedBag;
}
