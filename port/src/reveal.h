#pragma once
// Private members the engine has no getter for. Naming one in an explicit instantiation is allowed, so upstream stays as it is.
template<class Tag, typename Tag::Type Member> struct Reveal { friend typename Tag::Type Get( Tag ) { return Member; } };
