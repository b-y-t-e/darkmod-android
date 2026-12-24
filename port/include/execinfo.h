#pragma once
// backtrace() exists only from Android 13; implemented in port/src/backtrace.cpp
#ifdef __cplusplus
extern "C" {
#endif
int tdm_backtrace( void **buffer, int size );
char **tdm_backtrace_symbols( void *const *buffer, int size );
#ifdef __cplusplus
}
#endif
#define backtrace tdm_backtrace
#define backtrace_symbols tdm_backtrace_symbols
