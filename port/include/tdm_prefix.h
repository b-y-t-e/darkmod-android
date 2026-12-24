#pragma once
// idlib removes the INFINITY macro, which libc++ headers need: load them first.
#ifdef __cplusplus
#include <algorithm>
#include <chrono>
#include <cmath>
#include <filesystem>
#include <functional>
#include <random>
#include <regex>
#include <string>
#include <thread>
#include <vector>
#endif
