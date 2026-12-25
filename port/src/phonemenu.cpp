// The app's own menu: tells it what the game's menu would show, and does what the player chose there. The app draws it over the
// game's menu, which goes on working underneath; screens that missions change (briefings, shops, videos) stay the game's own.
#include "precompiled.h"
#include <deque>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include "framework/Session_local.h"
#include "game/Game_local.h"
#include "game/DownloadMenu.h"
#include "game/Missions/DownloadManager.h"
#include "game/Missions/MissionManager.h"
#include "game/Missions/ModInfo.h"
#include "game/Objectives/MissionData.h"
#include "ui/Window.h"
#include "ui/UserInterfaceLocal.h"
#include "android_port.h"

enum Screen { SCREEN_GAMES_OWN, SCREEN_MAIN, SCREEN_PAUSE, SCREEN_FAILED, SCREEN_START };		// the same numbers in PhoneMenu.java

static std::mutex menuLock;
static std::string shared;		// what the app reads
static int version;				// raised whenever that changes

static std::string now;
static std::deque<std::pair<std::string, std::string>> commands;
static int done, settle;		// commands carried out; polls to wait before the current one counts as such
static bool startNow;			// a mission was chosen, so after the restart of the engine go straight to its briefing
static bool dirty = true;
static std::string missions, saves, notes, watched;
static idUserInterface *scratch;	// a small GUI to hand to the engine where it wants one for its answers

// ------------------------------------------------------------ missions being downloaded, one after another

struct Transfer { int mission, language, version; };
static std::weak_ptr<CDownloadManager> owner;		// the engine makes a new one when it restarts, and forgets the downloads
static std::map<std::string, Transfer> running;		// one at most
static std::deque<std::string> waiting;
static std::map<std::string, char> ended;			// k: it is here, f: failed, m: the file on the server is wrong
enum { LIST_NONE, LIST_LOADING, LIST_READY, LIST_FAILED };
static int list = LIST_NONE;
static bool oldList;		// a mission was deleted, so the list lacks it
static bool reloading;		// the files of the chosen mission have changed under the engine
static std::string held;	// the chosen mission, its new files downloaded; put in place when the engine can restart
static Transfer heldTransfer;

static DownloadableMod *Find( const std::string &name ) {
	for ( DownloadableMod *m : gameLocal.m_MissionManager->GetPrimaryDownloadableMods() )
		if ( m->modName == name.c_str() ) return m;
	return nullptr;
}

static int Fetch( const idStringList &urls, const idStr &file, const idStr &sha256 ) {
	if ( urls.Num() == 0 ) return -1;
	CDownloadPtr download( new CDownload( urls, file, true ) );
	download->VerifySha256Checksum( sha256 );
	return gameLocal.m_DownloadManager->AddDownload( download );
}

static const char *const PARTS[] = { "", "_l10n" };		// of a mission: itself and its translations
static idStr Place( const std::string &name, const char *part, const char *end ) {
	return idStr( g_Global.GetDarkmodPath().c_str() ) + "/" + cv_tdm_fm_path.GetString() + name.c_str() + part + end;
}
static const char *const HELD = ".update";		// the engine does not take such a file for a new mission

static bool Current( const std::string &name ) { return gameLocal.m_MissionManager->GetCurrentModName() == name.c_str(); }

static void StartNext() {
	while ( running.empty() && !waiting.empty() ) {
		auto next = waiting.begin();		// the chosen mission last, because the engine has to restart then
		while ( next != waiting.end() && Current( *next ) ) ++next;
		if ( next == waiting.end() ) next = waiting.begin();
		const std::string name = *next;
		waiting.erase( next );
		const DownloadableMod *m = Find( name );
		if ( !m ) continue;
		const char *end = Current( name ) ? HELD : ".pk4";
		Transfer t = { Fetch( m->missionUrls, Place( name, PARTS[0], end ), m->missionSha256 ), Fetch( m->l10nPackUrls, Place( name, PARTS[1], end ), m->l10nPackSha256 ), m->version };
		if ( t.mission < 0 && t.language < 0 ) continue;
		if ( t.mission >= 0 && t.language >= 0 ) gameLocal.m_DownloadManager->GetDownload( t.mission )->SetRelatedDownloadId( t.language );
		running[name] = t;
	}
}

static CDownload::DownloadStatus Status( int id ) {
	CDownloadPtr d = id < 0 ? nullptr : gameLocal.m_DownloadManager->GetDownload( id );
	return d ? d->GetStatus() : CDownload::SUCCESS;		// there was nothing to download
}
static bool Over( int id ) {
	const CDownload::DownloadStatus s = Status( id );
	return s != CDownload::NOT_STARTED_YET && s != CDownload::IN_PROGRESS;
}
static void Forget( const Transfer &t, bool stop ) {
	for ( int id : { t.mission, t.language } ) {
		CDownloadPtr d = id < 0 ? nullptr : gameLocal.m_DownloadManager->GetDownload( id );
		if ( d && stop ) d->Stop( true );
		if ( d ) gameLocal.m_DownloadManager->RemoveDownload( id );
	}
}

// The engine looks for new files in the folder of missions, moves them into place and reads their titles.
static void LookForMissions() {
	CMissionManager &m = *gameLocal.m_MissionManager;
	m.ReloadModList();
	if ( m.GetNumNewMods() > 0 ) {
		m.RefreshMetaDataForNewFoundMods();
		m.ClearNewModList();
	}
	missions.clear();
}

static void Remember( const std::string &name, const Transfer &t ) {
	CModInfoPtr info = gameLocal.m_MissionManager->GetModInfo( name.c_str() );
	if ( t.mission >= 0 ) info->SetKeyValue( "downloaded_version", va( "%d", t.version ) );
	info->isL10NpackInstalled = t.language >= 0;
	gameLocal.m_MissionManager->SaveDatabase();
}

static void WatchDownloads( bool mainMenu ) {
	if ( list == LIST_LOADING && !gameLocal.m_MissionManager->IsDownloadableModsRequestInProgress() )
		list = gameLocal.m_MissionManager->GetPrimaryDownloadableMods().Num() > 0 ? LIST_READY : LIST_FAILED;
	if ( !running.empty() ) {
		auto [name, t] = *running.begin();
		gameLocal.m_DownloadManager->ProcessDownloads();		// the game's menu does this too, but not while a mission is paused
		if ( Over( t.mission ) && Over( t.language ) ) {
			const CDownload::DownloadStatus s = Status( t.mission ) != CDownload::SUCCESS || t.mission >= 0 ? Status( t.mission ) : Status( t.language );
			const bool language = Status( t.language ) == CDownload::SUCCESS;
			Forget( t, false );
			running.erase( name );
			ended[name] = s == CDownload::SUCCESS ? 'k' : s == CDownload::MALFORMED ? 'm' : 'f';
			if ( !language ) t.language = -1;
			if ( s == CDownload::SUCCESS && Current( name ) ) {
				held = name;
				heldTransfer = t;
			} else {
				LookForMissions();
				if ( s == CDownload::SUCCESS ) Remember( name, t );
			}
		}
	}
	StartNext();
	if ( !held.empty() && mainMenu && running.empty() && waiting.empty() ) {		// not under a mission being played, and not before the other downloads end
		for ( const char *part : PARTS ) rename( Place( held, part, HELD ), Place( held, part, ".pk4" ) );
		LookForMissions();
		Remember( held, heldTransfer );
		reloading = true;
		return cmdSystem->SetupReloadEngine( idCmdArgs() );
	}
	if ( oldList && running.empty() && list != LIST_LOADING ) {
		oldList = false;
		list = LIST_NONE;		// the app asks for a new one
	}
}

// ------------------------------------------------------------ the description: one line per thing, fields separated by tabs

// Text of the game starts with a 1 and has the game's own letters, that of a mission is as its author wrote it. Lines end with \r.
static std::string Field( const char *s, bool own = false ) {
	own = own || !idStr::Cmpn( s, "#str_", 5 );
	idStr text = own ? common->Translate( s ) : s;
	text.RemoveColors();
	std::string out = own ? "\1" : "", line;
	auto flush = [&] { out += own ? Port_Text( line.c_str() ) : line; line.clear(); };
	for ( const char *c = text; *c; c++ ) {
		if ( *c == '\n' ) { flush(); out += '\r'; }
		else if ( (byte)*c >= 32 ) line += *c;
		else if ( *c == '\t' ) line += ' ';
	}
	flush();
	return out;
}
static std::string Field( const std::string &s ) { return Field( s.c_str() ); }

static void DescribeMissions() {
	if ( !missions.empty() ) return;
	const idStr current = gameLocal.m_MissionManager->GetCurrentModName();
	for ( const CModInfoPtr &listed : gameLocal.m_MissionManager->GetPrimaryModList() ) {
		if ( !listed ) continue;
		const CModInfoPtr m = gameLocal.m_MissionManager->GetModInfo( listed->modName );		// the engine makes its list before it reads what was completed, so its own entries do not know
		const bool newer = m->requiredMajor > TDM_VERSION_MAJOR || ( m->requiredMajor == TDM_VERSION_MAJOR && m->requiredMinor > TDM_VERSION_MINOR );
		const int flags = ( m->modName == current ? 1 : 0 ) | ( m->ModCompleted() ? 2 : 0 ) | ( m->HasModNotes() ? 4 : 0 ) | ( newer ? 8 : 0 );
		missions += std::string( "M\t" ) + m->modName.c_str() + va( "\t%d\t", flags ) + Field( m->displayName ) + "\t" + Field( m->author ) + "\t" + Field( m->description )
			+ "\t" + ( m->ModCompleted() ? Field( m->GetModCompletedString(), true ) : "" ) + "\n";
	}
	missions += "\n";
}

static void DescribeSaves() {
	if ( !saves.empty() ) return;
	idStrList files;
	idList<fileTIME_T> times;
	sessLocal.GetSaveGameList( files, times );
	for ( int i = 0; i < times.Num(); i++ ) {
		const idStr &file = files[times[i].index];
		idStr name = file, map;
		idLexer src( LEXFL_NOERRORS | LEXFL_NOWARNINGS | LEXFL_NOFATALERRORS | LEXFL_NOSTRINGCONCAT );
		if ( src.LoadFile( "savegames/" + file + ".txt" ) ) {
			idToken token;
			if ( src.ReadToken( &token ) ) name = token;
			if ( src.ReadToken( &token ) ) map = token;
		}
		const idStr picture = "savegames/" + file + ".jpg";
		const bool has = fileSystem->ReadFile( picture, nullptr ) > 0;
		saves += std::string( "S\t" ) + file.c_str() + va( "\t%lld\t", (long long)times[i].timeStamp ) + Field( name, true ) + "\t" + Field( map, true )
			+ "\t" + ( has ? fileSystem->RelativePathToOSPath( picture, "fs_modSavePath" ) : "" ) + "\n";
	}
	saves += "\n";
}

static std::string DescribeDownloads() {
	std::string out = va( "L\t%d\n", list );
	if ( list != LIST_READY ) return out;
	for ( const DownloadableMod *m : gameLocal.m_MissionManager->GetPrimaryDownloadableMods() ) {
		const std::string name = m->modName.c_str();
		std::string state;
		auto r = running.find( name );
		if ( r != running.end() ) {
			CDownloadPtr d = gameLocal.m_DownloadManager->GetDownload( r->second.mission >= 0 ? r->second.mission : r->second.language );
			state = va( "%d", d ? idMath::ClampInt( 0, 100, (int)( d->GetProgressFraction() * 100 ) ) : 0 );
		} else if ( std::find( waiting.begin(), waiting.end(), name ) != waiting.end() ) state = "q";
		else if ( ended.count( name ) ) state = ended[name];
		out += "D\t" + name + va( "\t%d\t%.1f\t", m->isUpdate ? 1 : m->missionUrls.Num() == 0 ? 2 : 0, m->sizeMB ) + m->releaseDate.c_str() + "\t" + state
			+ "\t" + Field( m->title ) + "\t" + Field( m->author ) + "\n";
	}
	return out;
}

static idUserInterface *Scratch() {
	return scratch = uiManager->FindGui( "guis/tdm_waituntilready.gui", true, false, true );		// asked for every time: loading a mission deletes it
}
static void Tell( const char *command, idUserInterface *gui ) { gameLocal.HandleMainMenuCommands( command, gui ); }

static std::string DescribeObjectives() {
	idUserInterface *gui = Scratch();
	if ( !gui ) return "";
	gameLocal.m_MissionData->UpdateGUIState( gui );
	std::string out;
	for ( int i = 1, n = gui->GetStateInt( "NumVisibleObjectives" ); i <= n; i++ )
		out += va( "O\t%d\t", gui->GetStateInt( va( "obj%d_state", i ) ) ) + Field( gui->GetStateString( va( "obj%d_text", i ) ), true ) + "\n";
	return out;
}

// Settings the app asked for: a cvar, or "gui:" and a variable the engine's settings page would have.
static std::string DescribeSettings() {
	if ( watched.empty() ) return "";
	if ( watched.find( "gui:" ) != std::string::npos && Scratch() ) Tell( "loadSettings", scratch );
	std::string out = "V";
	idStrList names = idStr( watched.c_str() ).Split( " ", true );
	for ( const idStr &n : names ) out += std::string( "\t" ) + ( idStr::Cmpn( n, "gui:", 4 ) ? cvarSystem->GetCVarString( n ) : scratch ? scratch->GetStateString( n.c_str() + 4 ) : "" );
	return out + "\n";
}

static int Mode( idUserInterface *gui, const char *name ) { return gui->GetStateInt( va( "#MM_STATE_%s", name ), "-1" ); }

static int CurrentScreen() {
	if ( sessLocal.guiActive && sessLocal.guiActive == sessLocal.guiMsg ) return SCREEN_GAMES_OWN;
	if ( Port_IsPaused() ) return SCREEN_PAUSE;
	idUserInterface *gui = sessLocal.guiMainMenu;
	if ( !gui || sessLocal.guiActive != gui || sessLocal.insideExecuteMapChange ) return SCREEN_GAMES_OWN;
	if ( !gui->GetStateBool( "MsgBoxVisible" ) && Menu_Dialog( gui ) ) return SCREEN_GAMES_OWN;		// some window of the game's own wants an answer
	const int mode = gui->GetStateInt( "mode" );
	return mode == Mode( gui, "MAINMENU_NOTINGAME" ) ? SCREEN_MAIN : mode == Mode( gui, "MAINMENU_INGAME" ) ? SCREEN_PAUSE
		: mode == Mode( gui, "FAILURE" ) ? SCREEN_FAILED : mode == Mode( gui, "DIFF_SELECT" ) ? SCREEN_START : SCREEN_GAMES_OWN;
}

// The game's own screens that lead somewhere: the app shows big buttons for that over them.
enum { WAY_NONE, WAY_BOTH, WAY_SKIP, WAY_BACK, WAY_ON, WAY_SHOP, WAY_ANSWER };
static int Ways() {
	idUserInterface *gui = sessLocal.guiMainMenu;
	if ( sessLocal.guiActive && sessLocal.guiActive == sessLocal.guiMsg ) return WAY_ANSWER;		// the engine waits for it, also in the middle of a command
	if ( !gui || sessLocal.guiActive != gui || sessLocal.insideExecuteMapChange || gui->GetStateBool( "MsgBoxVisible" ) ) return WAY_NONE;
	const int mode = gui->GetStateInt( "mode" );
	static const std::pair<const char *, int> ways[] = { { "BRIEFING", WAY_BOTH }, { "DEBRIEFING", WAY_BOTH }, { "BRIEFING_VIDEO", WAY_SKIP }, { "DEBRIEFING_VIDEO", WAY_SKIP },
		{ "CREDITS", WAY_BACK }, { "SUCCESS", WAY_ON }, { "SHOP", WAY_SHOP } };
	for ( const auto &[name, way] : ways ) if ( mode == Mode( gui, name ) ) return way;
	return WAY_NONE;
}

static std::string Describe( int screen ) {
	std::string out = va( "P\t%d\t%d\t%s\t%d\n", screen, done, cvarSystem->GetCVarString( "sys_lang" ), screen == SCREEN_GAMES_OWN ? Ways() : 0 );
	idUserInterface *gui = sessLocal.guiMainMenu;
	if ( screen == SCREEN_GAMES_OWN ) return out;
	if ( !Port_IsPaused() && gui->GetStateBool( "MsgBoxVisible" ) ) {
		out += "X";
		for ( const char *s : { "MsgBoxTitle", "MsgBoxText" } ) out += "\t" + Field( gui->GetStateString( s ), true );
		for ( const char *s : { "Left", "Middle", "Right" } ) out += "\t" + ( gui->GetStateBool( va( "MsgBox%sButtonVisible", s ) ) ? Field( gui->GetStateString( va( "MsgBox%sButtonText", s ) ), true ) : "" );
		out += "\n";
	}
	if ( screen == SCREEN_START ) {
		out += va( "F\t%d\t%d", gui->GetStateInt( "diffSelect" ), gui->GetStateInt( "#ENABLE_MAINMENU_SHOP", "-1" ) != 0 && !gui->GetStateInt( "SkipShop" ) );
		for ( int i = 0; i < 3; i++ ) out += "\t" + Field( gui->GetStateString( va( "diff%dName", i ) ), true );
		out += "\n";
	}
	if ( screen != SCREEN_MAIN ) out += DescribeObjectives();
	DescribeMissions();
	DescribeSaves();
	out += missions + saves + notes + DescribeSettings();
	return screen == SCREEN_MAIN ? out + DescribeDownloads() : out;
}

// ------------------------------------------------------------ what the player chose

static void Go( const char *state ) {
	idUserInterface *gui = sessLocal.guiMainMenu;
	if ( !gui || sessLocal.guiActive != gui ) return;
	gui->SetStateInt( "targetmode", Mode( gui, state ) );
	gui->ResetWindowTime( "MainMenuModeSelect", 0 );
}

static void Play( const std::string &name ) {
	if ( Current( name ) ) {		// from the first mission of a campaign, with nothing left from the last time; makes the menu anew
		if ( sessLocal.guiMainMenu && sessLocal.guiActive == sessLocal.guiMainMenu ) Tell( "onStartMissionClicked", sessLocal.guiMainMenu );
		return;
	}
	if ( gameLocal.m_MissionManager->InstallMod( idStr( name.c_str() ) ) != CMissionManager::INSTALLED_OK ) return;
	startNow = true;
	cmdSystem->SetupReloadEngine( idCmdArgs() );
}

static void Answer( const char *button ) {
	idUserInterface *gui = sessLocal.guiMainMenu;
	if ( !gui || !gui->GetStateBool( "MsgBoxVisible" ) ) return;
	const idStr command = gui->GetStateString( va( "MsgBox%sButtonCmd", button ) );
	gui->SetStateBool( "MsgBoxVisible", false );
	gui->StateChanged( com_frameTime );
	if ( !command.IsEmpty() ) sessLocal.DispatchCommand( gui, command );
}

static void Run( const std::string &what, const std::string &with ) {
	settle = 30;				// the game's menu answers a moment later, and only then may load a mission
	if ( what == "go" ) return Go( with.c_str() );
	if ( what == "play" ) return Play( with );
	if ( what == "way" ) {
		const int way = Ways();		// the player may have been faster with the game's own button
		if ( way == WAY_NONE ) return;
		if ( with == "back" ) return Go( way == WAY_BACK ? "MAINMENU" : "BACKWARD" );
		if ( way != WAY_SHOP ) return Go( "FORWARD" );
		sessLocal.guiMainMenu->HandleNamedEvent( "SkipShop" );		// takes what was bought and goes on
		return;
	}
	if ( what == "end" || what == "load" ) {
		if ( Port_IsPaused() ) Port_Pause( false );
		if ( what == "load" ) sessLocal.LoadGame( with.c_str() );
		else cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "disconnect\n" );
		return;
	}
	if ( what == "restart" || what == "box" ) {
		if ( what == "box" ) Answer( with.c_str() );
		else if ( sessLocal.guiMainMenu ) sessLocal.DispatchCommand( sessLocal.guiMainMenu, "restart" );
		return;
	}
	if ( what == "quit" ) return cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "quit\n" );
	settle = 0;					// the rest is done at once
	if ( what == "resume" ) {
		if ( Port_IsPaused() ) Port_Pause( false );
		else if ( sessLocal.guiMainMenu && sessLocal.guiActive == sessLocal.guiMainMenu ) sessLocal.DispatchCommand( sessLocal.guiMainMenu, "close" );
	} else if ( what == "save" ) {
		const bool room = Sys_GetDriveFreeSpace( cvarSystem->GetCVarString( "fs_savepath" ) ) >= 25;		// the engine would ask about it and wait
		if ( !room || !sessLocal.SaveGame( with.c_str() ) ) common->Warning( "the game was not saved" );
		saves.clear();
	} else if ( what == "delete" ) {
		for ( const char *end : { ".save", ".tga", ".jpg", ".txt" } ) fileSystem->RemoveFile( ( "savegames/" + with + end ).c_str() );
		saves.clear();
	} else if ( what == "difficulty" ) {
		idUserInterface *gui = sessLocal.guiMainMenu;
		if ( CurrentScreen() != SCREEN_START ) return;
		gui->SetStateInt( "diffSelect", atoi( with.c_str() ) );
		Tell( "diffSelect", gui );
	} else if ( what == "missions" ) {
		LookForMissions();
		oldList = list != LIST_NONE;
	} else if ( what == "notes" ) {
		CModInfoPtr m = gameLocal.m_MissionManager->GetModInfo( with.c_str() );
		notes = "N\t" + with + "\t" + Field( m->GetModNotes() ) + "\n";
	} else if ( what == "online" ) {
		if ( list == LIST_LOADING || !running.empty() || !held.empty() || CurrentScreen() != SCREEN_MAIN ) return;
		ended.clear();
		gameLocal.m_DownloadMenu->HandleCommands( "refreshavailablemissionlist", sessLocal.guiMainMenu );
		list = LIST_LOADING;
	} else if ( what == "get" ) {
		if ( running.count( with ) || std::find( waiting.begin(), waiting.end(), with ) != waiting.end() ) return;
		ended.erase( with );
		waiting.push_back( with );
	} else if ( what == "stop" ) {
		waiting.erase( std::remove( waiting.begin(), waiting.end(), with ), waiting.end() );
		auto r = running.find( with );
		if ( r == running.end() ) return;
		Forget( r->second, true );
		running.erase( r );
	} else if ( what == "watch" ) watched = with;
	else {
		const size_t a = with.find( ' ' ), b = with.find( ' ', a + 1 );
		if ( a == std::string::npos ) return;
		const std::string name = with.substr( 0, a ), value = with.substr( a + 1, b - a - 1 );
		if ( what == "cvar" ) {
			cvarSystem->SetCVarString( name.c_str(), value.c_str() );
			if ( name == "tdm_lod_bias" ) cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "tdm_lod_bias_changed\n" );
		} else if ( what == "gui" && Scratch() ) {		// variable, value, and the command that makes the engine read it
			scratch->SetStateString( name.c_str(), value.c_str() );
			Tell( with.c_str() + b + 1, scratch );
		} else if ( what == "language" && Scratch() ) {
			settle = 30;		// the menu is made anew
			Tell( "setLang", scratch );
			Tell( value.c_str(), scratch );
			missions.clear();
		}
	}
}

// Commands run from the engine's own queue, like those of its console: some of them load a mission or restart the engine.
static void RunNext_f( const idCmdArgs & ) {
	if ( commands.empty() || settle ) return;
	const auto [what, with] = commands.front();
	commands.pop_front();
	struct Count { ~Count() { if ( !settle ) done++; dirty = true; } } count;		// also when an error of the engine throws
	Run( what, with );
}

void Port_Menu( const std::string &what, const std::string &with ) { Port_Post( [=] { commands.emplace_back( what, with ); } ); }

// ------------------------------------------------------------ once per input poll

int Port_UpdateMenu() {
	static int next, last = -1;
	static bool asked;
	if ( owner.lock() != gameLocal.m_DownloadManager ) {		// the engine has just started, or started again
		owner = gameLocal.m_DownloadManager;
		running.clear();
		waiting.clear();
		ended.clear();
		missions.clear();
		saves.clear();
		notes.clear();
		scratch = nullptr;
		list = LIST_NONE;
		asked = oldList = reloading = false;
		held.clear();
		for ( const char *part : PARTS ) remove( Place( gameLocal.m_MissionManager->GetCurrentModName().c_str(), part, HELD ) );		// of a download cut off
	}
	if ( reloading ) return version;
	static int result = MISSION_NOTEVENSTARTED;
	if ( result != gameLocal.m_MissionResult ) {
		result = gameLocal.m_MissionResult;
		if ( result == MISSION_COMPLETE ) gameLocal.m_MissionManager->SaveDatabase();		// the engine writes it only when it quits, and Android rarely lets it
	}
	const int screen = CurrentScreen(), time = Sys_Milliseconds();
	if ( screen != last ) {
		saves.clear();
		missions.clear();		// one of them may have been completed
		dirty = true;
		last = screen;
	}
	if ( startNow ) {
		static int still;
		still = screen == SCREEN_MAIN ? still + 1 : 0;
		settle = 30;
		if ( still < 10 ) return version;
		startNow = false;
		still = 0;
		Go( "FORWARD" );
	}
	if ( settle && --settle == 0 ) {
		done++;
		dirty = true;
	}
	if ( !commands.empty() && !settle && !asked ) {
		cmdSystem->AddCommand( "android_menu", RunNext_f, CMD_FL_SYSTEM, "does what was chosen in the app's menu" );
		cmdSystem->BufferCommandText( CMD_EXEC_APPEND, "android_menu\n" );
		asked = true;
	} else asked = false;
	if ( !dirty && time < next && time > next - 1000 ) return version;
	next = time + 250;
	dirty = false;
	if ( screen != SCREEN_GAMES_OWN ) WatchDownloads( screen == SCREEN_MAIN );
	if ( reloading ) return version;
	std::string text = Describe( screen );
	if ( text == now ) return version;
	now = std::move( text );
	std::lock_guard<std::mutex> l( menuLock );
	shared = now;
	return ++version;
}

std::string Port_GetMenu() {
	std::lock_guard<std::mutex> l( menuLock );
	return shared;
}
