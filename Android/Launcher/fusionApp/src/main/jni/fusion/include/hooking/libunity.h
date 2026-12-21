// Copyright (c) 2026 XtraCube
#ifndef FUSIONCORE_LIBUNITY_H
#define FUSIONCORE_LIBUNITY_H

#include <string>

// Loads the complete libunity at libUnityPath and patches it so it can run the game.
// On any failure libUnityPath is set to fallbackLibUnityPath (the game's own library).
void try_hook_libunity(std::string &libUnityPath, const std::string &fallbackLibUnityPath);

#endif //FUSIONCORE_LIBUNITY_H
