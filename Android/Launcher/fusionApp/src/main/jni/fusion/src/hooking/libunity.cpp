// Copyright (c) 2026 XtraCube
#include <hooking/libunity.h>
#include <dlfcn.h>
#include <external/dobby.h>
#include <logger.h>
#include <utilities/elf.h>
#include <utilities/library.h>
#include <filesystem>

#define TAG "LibUnityHook"

namespace fs = std::filesystem;

using scripting_method_invoke_fn = void* (*)(void* method, void* obj, void* args, void* exc, bool);
static scripting_method_invoke_fn original_scripting_method_invoke = nullptr;

// The complete libunity looks up scripting methods for engine features the game's code does not
// contain; those lookups come back null, and invoking a null method crashes. Skip them instead.
static void* scripting_method_invoke_hook(void* method, void* obj, void* args, void* exc, bool something) {
    if (!method) {
        return nullptr;
    }

    return original_scripting_method_invoke(method, obj, args, exc, something);
}

// Supernova: every failure falls back to the game's own libunity. Upstream FusionCore kept the
// complete library on some of these paths, which runs it without the hook above.
void try_hook_libunity(std::string &libUnityPath, const std::string &fallbackLibUnityPath) {
    const std::string completePath = libUnityPath;
    libUnityPath = fallbackLibUnityPath;

    fs::path sym_path = fs::path(completePath).replace_extension("sym.so");
    std::error_code ec;
    if (!fs::exists(completePath, ec) || !fs::exists(sym_path, ec))
    {
        log_format(LogLevel::ERROR, TAG, "libunity or libunity.sym.so is missing next to {}", completePath);
        return;
    }

    uintptr_t rva = get_rva_from_sym_file(sym_path.c_str(),
                                          "_Z23scripting_method_invoke18ScriptingMethodPtr18ScriptingObjectPtrR18ScriptingArgumentsP21ScriptingExceptionPtrb");
    if (rva == 0)
    {
        log(LogLevel::ERROR, TAG, "Failed to find scripting_method_invoke in libunity.sym.so");
        return;
    }

    // Never closed: Unity is loaded from this same path right after.
    void *handle = dlopen(completePath.c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (!handle)
    {
        const char *error = dlerror();
        log_format(LogLevel::ERROR, TAG, "Failed to load {}: {}", completePath, error ? error : "unknown error");
        return;
    }

    uintptr_t base = get_module_base(completePath.c_str(), "JNI_OnLoad");
    if (base == 0)
    {
        log(LogLevel::ERROR, TAG, "Failed to find base address of libunity");
        return;
    }

    void *target = reinterpret_cast<void *>(base + rva);
    log_format(LogLevel::INFO, TAG, "scripting_method_invoke at 0x{:x} (base 0x{:x})", base + rva, base);
    if (DobbyHook(target,
                  reinterpret_cast<dobby_dummy_func_t>(scripting_method_invoke_hook),
                  reinterpret_cast<dobby_dummy_func_t *>(&original_scripting_method_invoke)) != 0)
    {
        log(LogLevel::ERROR, TAG, "Failed to hook scripting_method_invoke");
        return;
    }

    log(LogLevel::INFO, TAG, "Hooked scripting_method_invoke; using the complete libunity");
    libUnityPath = completePath;
}
