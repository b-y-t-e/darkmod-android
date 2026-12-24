#pragma once
// Engine-thread side of input; call only from functions given to Port_Post().
void Input_Key( int glfwKey, int action );
void Input_Char( unsigned c );
void Input_MouseMove( double dx, double dy );
void Input_MouseButton( int button, int action );
void Input_Scroll( double dy );
// thread-safe
void Input_PadButton( int button, bool down );
void Input_PadAxis( int axis, float value );
