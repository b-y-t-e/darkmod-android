#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unwind.h>

struct State { void **cur, **end; };

static _Unwind_Reason_Code Step( _Unwind_Context *ctx, void *arg ) {
	State *s = (State *)arg;
	uintptr_t pc = _Unwind_GetIP( ctx );
	if ( pc ) {
		if ( s->cur == s->end )
			return _URC_END_OF_STACK;
		*s->cur++ = (void *)pc;
	}
	return _URC_NO_REASON;
}

extern "C" int tdm_backtrace( void **buffer, int size ) {
	State s{ buffer, buffer + size };
	_Unwind_Backtrace( Step, &s );
	return int( s.cur - buffer );
}

// One block, like glibc: the caller frees only the returned pointer.
extern "C" char **tdm_backtrace_symbols( void *const *buffer, int size ) {
	const int LINE = 256;
	char **res = (char **)calloc( 1, size * ( sizeof( char * ) + LINE ) + 1 );
	char *text = (char *)( res + size );
	for ( int i = 0; i < size; i++, text += LINE ) {
		Dl_info info;
		res[i] = text;
		if ( dladdr( buffer[i], &info ) && info.dli_fname ) {
			const char *file = strrchr( info.dli_fname, '/' );
			snprintf( text, LINE, "%s(%s+0x%zx)", file ? file + 1 : info.dli_fname, info.dli_sname ? info.dli_sname : "",
				(size_t)( (char *)buffer[i] - (char *)( info.dli_sname ? info.dli_saddr : info.dli_fbase ) ) );
		} else
			snprintf( text, LINE, "%p", buffer[i] );
	}
	return res;
}
