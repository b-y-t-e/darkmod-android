#pragma once
// Called by upstream's Downloader.cpp, see port/rules/40-installer.toml.

/// Certificates and the rest that differs from a PC.
void PrepareCurl( void *curl );
/// Is it worth asking again? Waits until there is a network when it is.
bool ConnectionLost( int curlCode );
/// Does the player want to stop?
bool Stopped();
