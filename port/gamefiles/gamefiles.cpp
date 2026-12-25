// Downloads the game files with the code of the official installer (tdm_installer), for GameDownload.java.
// The installer first downloads everything and then puts the packages together. Here each package is
// finished before the next one, so an interruption costs only a part of one package.
#include <android/log.h>
#include <curl/curl.h>
#include <jni.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <filesystem>
#include <fstream>
#include <map>
#include <regex>
#include <set>
#include <string>
#include "ChecksummedZip.h"
#include "Constants.h"
#include "Downloader.h"
#include "InstallerConfig.h"
#include "Utils.h"
#include "ZipSync.h"
#include "gamefiles.h"

using namespace ZipSync;

static const char *USER_AGENT = "tdm-android";
static std::string certificates;
static char curlError[CURL_ERROR_SIZE];

void PrepareCurl( void *curl ) {
	curl_easy_setopt( curl, CURLOPT_CAINFO, certificates.c_str() );
	curl_easy_setopt( curl, CURLOPT_NOSIGNAL, 1L );
	curl_easy_setopt( curl, CURLOPT_ERRORBUFFER, curlError );
}

namespace {

class AndroidLog : public Logger {
	void Message( LogCode, Severity severity, const char *message ) override {
		if ( severity >= sevInfo )
			__android_log_write( severity >= sevWarning ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "tdm-files", message );
	}
};

/// GameDownload.java
class Job {
	JNIEnv *env;
	jobject job;
	jmethodID report, start, damaged, waitForNetwork;
	jfieldID stopped;
public:
	Job( JNIEnv *env, jobject job ) : env( env ), job( job ) {
		jclass c = env->GetObjectClass( job );
		report = env->GetMethodID( c, "report", "(Ljava/lang/String;JJJ)Z" );
		start = env->GetMethodID( c, "start", "(J)Z" );
		damaged = env->GetMethodID( c, "damaged", "()V" );
		waitForNetwork = env->GetMethodID( c, "waitForNetwork", "()V" );
		stopped = env->GetFieldID( c, "stopped", "Z" );
	}
	/// Returns false when the player wants to stop. complete: bytes of finished packages.
	/// file: empty while the files that are here are being checked. total: 0 while the lists of files are being read.
	bool Report( const std::string &file, uint64_t complete, uint64_t done, uint64_t total ) {
		jstring name = env->NewStringUTF( file.c_str() );
		bool go = env->CallBooleanMethod( job, report, name, jlong( complete ), jlong( done ), jlong( total ) );
		env->DeleteLocalRef( name );
		return go;
	}
	/// Called before the first change. Returns false when there is not enough space.
	bool Start( uint64_t space ) { return env->CallBooleanMethod( job, start, jlong( space ) ); }
	/// From now on the game that is here must not pass for a complete one.
	void Damaged() { env->CallVoidMethod( job, damaged ); }
	void WaitForNetwork() { env->CallVoidMethod( job, waitForNetwork ); }
	bool Stopped() { return env->GetBooleanField( job, stopped ); }
};

Job *job;

} // namespace

bool ConnectionLost( int curlCode ) {
	switch ( curlCode ) {
	case CURLE_COULDNT_RESOLVE_HOST: case CURLE_COULDNT_CONNECT: case CURLE_SSL_CONNECT_ERROR: case CURLE_PARTIAL_FILE:
	case CURLE_GOT_NOTHING: case CURLE_SEND_ERROR: case CURLE_RECV_ERROR:
		sleep( 2 );
		[[fallthrough]];
	case CURLE_OPERATION_TIMEDOUT:
		g_logger->warningf( "%s", curlError );
		job->WaitForNetwork();
		return true;
	}
	return false;
}

bool Stopped() { return job->Stopped(); }

namespace {

void RemoveIfExists( const std::string &path ) {
	if ( IfFileExists( path ) )
		RemoveFile( path );
}

InstallerConfig ReadConfig( const std::string &cache ) {
	const std::string path = cache + "/" TDM_INSTALLER_CONFIG_FILENAME;
	Downloader downloader;
	downloader.SetUserAgent( USER_AGENT );
	downloader.EnqueueDownload( DownloadSource( TDM_INSTALLER_CONFIG_URL ), [&]( const void *data, uint32_t size ) {
		StdioFileHolder f( path.c_str(), "wb" );
		ZipSyncAssert( fwrite( data, 1, size, f ) == size );
	} );
	downloader.DownloadAll();
	IniData ini = ReadIniFile( path.c_str() );
	for ( auto &section : ini )		// the servers are listed without encryption, but all of them have it
		for ( auto &line : section.second )
			if ( line.second.compare( 0, 7, "http://" ) == 0 )
				line.second.insert( 4, "s" );
	InstallerConfig config;
	config.InitFromIni( ini );
	return config;
}

/// "release214" for "TDM 2.14", or its corrected edition such as "release214a".
std::string FindVersion( const InstallerConfig &config, const std::string &engine ) {
	const std::string number = std::regex_replace( engine, std::regex( "\\D" ), "" );
	std::string best;
	for ( const std::string &v : config.GetAllVersions() )
		if ( std::regex_match( v, std::regex( "release" + number + "[a-z]?" ) ) && v > best )
			best = v;
	ZipSyncAssertF( !best.empty(), "%s is not on the servers", engine.c_str() );
	return best;
}

std::set<std::string> silentServers;		// kept between attempts, because finding out may take minutes

/// The list of files of one version. A list downloaded before is used again when the server still has the same.
Manifest ReadList( InstallerConfig &config, const std::string &version, bool trusted, const std::string &cache ) {
	while ( true ) {
		const std::string url = config.ChooseManifestUrl( version, trusted ), server = url.substr( 0, url.find( '/', 8 ) );
		if ( !trusted && silentServers.count( server ) ) {
			config.RemoveFailingUrl( url );		// when none is left, choosing one fails
			continue;
		}
		try {
			Downloader first, whole;
			first.SetUserAgent( USER_AGENT );
			whole.SetUserAgent( USER_AGENT );
			const HashDigest hash = GetHashesOfRemoteChecksummedZips( first, { url } )[0];
			ZipSyncAssertF( !( hash == HashDigest() ), "%s has no checksum", url.c_str() );
			const std::string path = cache + "/" + hash.Hex() + ".iniz";
			Manifest list;
			if ( IfFileExists( path ) ) {
				try {
					list.ReadFromIni( ReadIniFile( path.c_str() ), GetDirPath( url ) );
					return list;
				} catch ( const ErrorException & ) { RemoveFile( path ); }
			}
			std::vector<std::string> part = { path + ".part" };
			DownloadChecksummedZips( whole, { url }, { hash }, {}, part );
			ZipSyncAssertF( GetHashOfChecksummedZip( part[0].c_str() ) == hash, "%s is damaged", url.c_str() );
			list.ReadFromIni( ReadIniFile( part[0].c_str(), IniMode::Zipped ), GetDirPath( url ) );		// compares the contents with the checksum
			RenameFile( part[0], path );
			return list;
		} catch ( const ErrorException &e ) {
			if ( trusted || Stopped() )
				throw;
			silentServers.insert( server );
		}
	}
}

uint64_t SizeOf( const Manifest &files ) {
	uint64_t size = 0;
	for ( int i = 0; i < files.size(); i++ )
		size += files[i].props.compressedSize;
	return size;
}

struct Package {
	Manifest files;		// those that are in the list too; none when the package is damaged
	bool same = false;		// needs no change
	bool damaged = false;		// or not there at all
};

/// Compares the package with the list. Without check only its table of contents is read, with it every byte.
Package Look( const std::string &path, const Manifest &list, bool check ) {
	Package here;
	std::map<std::string, const FileMetainfo *> listed;
	for ( int i = 0; i < list.size(); i++ )
		listed[list[i].filename] = &list[i];
	int count = 0;
	try {
		UnzFileHolder zip( path.c_str() );
		for ( int e = unzGoToFirstFile( zip ); e != UNZ_END_OF_LIST_OF_FILE; e = unzGoToNextFile( zip ) ) {
			SAFE_CALL( e );
			FileMetainfo f;
			f.compressedHash.Clear();
			AnalyzeCurrentFile( zip, f, false, false );
			count++;
			auto found = listed.find( f.filename );
			if ( found == listed.end() )
				continue;
			const FileMetainfo &l = *found->second;
			if ( l.props.crc32 != f.props.crc32 || l.props.contentsSize != f.props.contentsSize )
				continue;
			if ( check )
				AnalyzeCurrentFile( zip, f, false, true );
			else if ( l.props.compressedSize == f.props.compressedSize )
				f.compressedHash = l.compressedHash;
			if ( check && !( f.compressedHash == l.compressedHash ) ) {		// damaged, or only packed differently
				AnalyzeCurrentFile( zip, f, true, false );
				ZipSyncAssertF( f.contentsHash == l.contentsHash, "%s in it is damaged", f.filename.c_str() );
			}
			f.contentsHash = l.contentsHash;
			f.zipPath = PathAR{ path, l.zipPath.rel };
			f.package = l.package;
			f.location = FileLocation::Local;
			here.files.AppendFile( f );
		}
	} catch ( const ErrorException &e ) {
		g_logger->warningf( "%s: %s", path.c_str(), e.what() );
		here.files.Clear();
		here.damaged = true;
		return here;
	}
	here.same = count == list.size() && here.files.size() == count;
	return here;
}

bool IsZip( const std::string &path ) {
	unzFile zip = unzOpen( path.c_str() );
	if ( zip )
		unzClose( zip );
	return zip != nullptr;
}

/// Packages that were read whole, or made here, so that going on after an interruption does not read them again.
class Verified {
	const std::string root, path;
	std::set<std::string> lines;
	std::string Line( const std::string &name ) const {
		struct stat s = {};
		stat( ( root + "/" + name ).c_str(), &s );
		return std::to_string( s.st_size ) + " " + std::to_string( s.st_mtim.tv_sec ) + "." + std::to_string( s.st_mtim.tv_nsec ) + " " + name;
	}
public:
	Verified( const std::string &root, const std::string &cache ) : root( root ), path( cache + "/verified.txt" ) {
		std::ifstream in( path );
		for ( std::string l; std::getline( in, l ); )
			lines.insert( l );
	}
	bool Has( const std::string &name ) const { return lines.count( Line( name ) ) > 0; }
	void Add( const std::string &name ) {
		const int f = open( ( root + "/" + name ).c_str(), O_RDONLY );		// it must be on the disk before the note about it
		fsync( f );
		close( f );
		const std::string l = Line( name );
		if ( lines.insert( l ).second )
			std::ofstream( path, std::ios::app ) << l << "\n";
	}
};

void RemoveLeftovers( const std::string &path ) {
	for ( int i = 0; i < 100; i++ )
		RemoveIfExists( PrefixFile( path, "__download" + std::to_string( i ) + "__" ) );
	RemoveIfExists( PrefixFile( path, "__repacked__" ) );
	RemoveIfExists( PrefixFile( path, "__reduced__" ) );
}

/// firstTime: false when the game has been complete before.
void Fetch( const std::string &root, const std::string &cache, const std::string &engine, bool firstTime ) {
	if ( silentServers.size() > 2 )
		silentServers.clear();
	InstallerConfig config = ReadConfig( cache );
	const std::string version = FindVersion( config, engine );
	Manifest target = ReadList( config, version, true, cache );		// says what the files must be; the other servers only deliver them
	target.ReRoot( root );
	const uint64_t total = SizeOf( target );
	std::map<std::string, Manifest> packages, installed;
	for ( int i = 0; i < target.size(); i++ )
		packages[target[i].zipPath.rel].AppendFile( target[i] );
	const std::string notes = root + "/" TDM_INSTALLER_LOCAL_MANIFEST;		// what this app or the installer has put here
	if ( IfFileExists( notes ) ) {
		try {
			Manifest old;
			old.ReadFromIni( ReadIniFile( notes.c_str() ), root );
			for ( int i = 0; i < old.size(); i++ )
				installed[old[i].zipPath.rel].AppendFile( old[i] );
		} catch ( const std::exception &e ) { g_logger->warningf( "%s: %s", notes.c_str(), e.what() ); }
	}

	// which packages are missing or old, and where on the servers their files are
	Verified verified( root, cache );
	Manifest result;
	std::map<std::string, Manifest> missing;		// with the files that can be taken from the old package
	std::map<HashDigest, uint32_t> wanted;		// with the size
	uint64_t complete = 0;
	for ( const auto &p : packages ) {
		if ( !job->Report( "", complete, complete, total ) )
			return;
		const std::string path = root + "/" + p.first;
		const bool exists = IfFileExists( path );
		Package here;
		here.damaged = !exists;
		if ( exists )
			here = Look( path, p.second, !verified.Has( p.first ) );
		// The game itself updates and removes missions. Those are the player's.
		const bool own = p.first.compare( 0, 4, "fms/" ) == 0 && ( exists ? !here.same && IsZip( path ) && !Look( path, installed[p.first], false ).same : !firstTime );
		if ( here.same || own ) {
			complete += SizeOf( p.second );
			result.AppendManifest( here.same ? here.files : Manifest() );
			if ( here.same )
				verified.Add( p.first );
			continue;
		}
		if ( here.damaged )
			job->Damaged();
		missing[p.first] = here.files;
		std::map<HashDigest, uint32_t> files;
		for ( int i = 0; i < p.second.size(); i++ )
			files[p.second[i].compressedHash] = p.second[i].props.compressedSize;
		for ( int i = 0; i < here.files.size(); i++ )
			files.erase( here.files[i].compressedHash );
		wanted.insert( files.begin(), files.end() );
	}
	Manifest remote;
	for ( const std::string &v : config.GetProvidedVersions( version ) ) {		// a version has only its new files, the rest is with the older ones
		if ( wanted.empty() )
			break;
		if ( !job->Report( "", 0, 0, 0 ) )
			return;
		const Manifest list = ReadList( config, v, false, cache );
		for ( int i = 0; i < list.size(); i++ ) {
			const FileMetainfo &l = list[i];
			auto w = wanted.find( l.compressedHash );
			// this server is not trusted: no more bytes than the file has, and no way out of the folder
			if ( l.location != FileLocation::RemoteHttp || w == wanted.end() || l.zipPath.rel.find( ".." ) != std::string::npos ||
				uint64_t( l.byterange[1] ) != uint64_t( l.byterange[0] ) + 30 + l.filename.size() + w->second )
				continue;
			remote.AppendFile( l );
			wanted.erase( w );
		}
	}
	ZipSyncAssertF( wanted.empty(), "%d files are not on the servers", int( wanted.size() ) );

	// the old package, the downloaded parts and the new package are there at the same time
	int64_t used = 0, most = 0;
	for ( const auto &m : missing ) {
		const std::string path = root + "/" + m.first;
		if ( !m.second.size() && IfFileExists( path ) )
			used -= std::filesystem::file_size( path );		// goes away first
	}
	for ( const auto &m : missing ) {
		const std::string path = root + "/" + m.first;
		const int64_t size = SizeOf( packages[m.first] );
		most = std::max( most, used + 2 * size );
		used += size - ( m.second.size() ? int64_t( std::filesystem::file_size( path ) ) : 0 );
	}
	if ( !missing.empty() && !job->Start( most + ( 50 << 20 ) ) )
		return;
	for ( const auto &m : missing )
		if ( !m.second.size() )
			RemoveIfExists( root + "/" + m.first );		// nothing of use in it

	for ( const auto &m : missing ) {
		const std::string &name = m.first, path = root + "/" + name;
		const Manifest &package = packages[name];
		const uint64_t size = SizeOf( package );
		std::set<HashDigest> hashes;
		for ( int i = 0; i < package.size(); i++ )
			hashes.insert( package[i].compressedHash );
		Manifest provided = m.second;
		provided.AppendManifest( remote.Filter( [&]( const FileMetainfo &f ) { return hashes.count( f.compressedHash ) > 0; } ) );
		UpdateProcess update;
		update.Init( package, provided, root );
		ZipSyncAssertF( update.DevelopPlan( UpdateType::SameCompressed ), "%s cannot be put together", name.c_str() );
		bool stop = false;
		const auto progress = [&]( double ratio, const char * ) {
			stop |= !job->Report( name, complete, complete + uint64_t( size * std::min( ratio, 1.0 ) ), total );
			return int( stop );
		};
		const auto finish = [&]( double, const char * ) { return progress( 1, "" ); };
		update.DownloadRemoteFiles( progress, finish, USER_AGENT, false );
		update.RepackZips( finish );
		RemoveLeftovers( path );
		const Package made = Look( path, package, false );
		ZipSyncAssertF( made.same, "%s is not as it should be", name.c_str() );
		result.AppendManifest( made.files );
		verified.Add( name );
		complete += size;
		if ( !job->Report( name, complete, complete, total ) )
			return;
	}

	for ( const auto &e : std::filesystem::directory_iterator( root ) ) {		// packages this version no longer has would override its files
		const std::string name = e.path().filename().string();
		if ( name.compare( 0, 4, "tdm_" ) == 0 && e.path().extension() == ".pk4" && !packages.count( name ) )
			RemoveFile( e.path().string() );
	}
	WriteIniFile( notes.c_str(), result.WriteToIni() );
}

std::string Text( JNIEnv *env, jstring s ) {
	const char *chars = env->GetStringUTFChars( s, nullptr );
	std::string text = chars;
	env->ReleaseStringUTFChars( s, chars );
	return text;
}

} // namespace

/// Returns what went wrong, null when nothing did. When the player has stopped it, that is not an error.
extern "C" JNIEXPORT jstring JNICALL Java_io_github_tdmandroid_GameDownload_fetch( JNIEnv *env, jobject self, jstring root, jstring cache, jstring engine, jstring authorities, jboolean firstTime ) {
	static AndroidLog log;
	g_logger = &log;
	certificates = Text( env, authorities );
	Job current( env, self );
	job = &current;
	try {
		Fetch( Text( env, root ), Text( env, cache ), Text( env, engine ), firstTime );
	} catch ( const ErrorException &e ) {
		return e.code() == lcUserInterrupt ? nullptr : env->NewStringUTF( e.what() );
	} catch ( const std::exception &e ) {
		return env->NewStringUTF( e.what() );
	}
	return nullptr;
}
