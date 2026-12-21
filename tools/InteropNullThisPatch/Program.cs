// Supernova: lets a Harmony patch run on a game method that the game calls without an instance.
//
// The Android build of the game is compiled with clang, which passes nothing meaningful for an
// argument the callee never reads. An instance method that does not use `this`
// (InnerNetClient.GetConnectionData, ExileController.ReEnableGameplay, ...) is then entered with
// a null instance when its caller is the game's own code. Unpatched, nobody notices. Patched with
// Harmony, the call goes through the interop wrapper of the method, which starts with
// IL2CPP.Il2CppObjectBaseToPtrNotNull(this) and throws NullReferenceException before it reaches
// the game's code: the original never runs ("During invoking native->managed trampoline" in the
// log). The Windows build always passes the instance, so the same mods work there.
//
// Il2CppDetourMethodPatcher.CopyOriginal() builds the copy of that wrapper which Harmony weaves
// the patches into. This tool makes it replace the null-checking conversion of `this` with the
// plain one (IL2CPP.Il2CppObjectBaseToPtr, null -> 0) in that copy only, so the original is
// called with the null instance it was given. Wrappers called from mod code keep their check.
//
// Modifies core/Il2CppInterop.HarmonySupport.dll (LGPL-3.0) inside BepInEx-arm64.zip.
//
// Usage: dotnet run --project tools/InteropNullThisPatch -- <in .dll|.zip> <out>
//   A .zip is rewritten with the patched core/Il2CppInterop.HarmonySupport.dll; in and out may
//   be the same file. A file that is already patched is left as it is.
using System.IO.Compression;
using Mono.Cecil;
using Mono.Cecil.Cil;

if (args.Length != 2) { Console.Error.WriteLine("usage: InteropNullThisPatch <in .dll|.zip> <out>"); return 2; }
var inPath = Path.GetFullPath(args[0]);
var outPath = Path.GetFullPath(args[1]);
const string Entry = "core/Il2CppInterop.HarmonySupport.dll";
const string HelperName = "SupernovaAllowNullThis";

if (!inPath.EndsWith(".zip", StringComparison.OrdinalIgnoreCase))
{
    // Next to a single DLL, the assemblies it references are looked for in its own directory.
    var dir = Path.GetDirectoryName(inPath);
    var r = Patch(File.ReadAllBytes(inPath), name => { var p = Path.Combine(dir, name + ".dll"); return File.Exists(p) ? File.ReadAllBytes(p) : null; }, out var bytes);
    if (r == 0) File.WriteAllBytes(outPath, bytes);
    else if (r == 3 && !string.Equals(inPath, outPath, StringComparison.OrdinalIgnoreCase)) File.Copy(inPath, outPath, overwrite: true);
    return r == 3 ? 0 : r;
}

var entries = new List<(string Name, DateTimeOffset Time, byte[] Data)>();
using (var zip = ZipFile.OpenRead(inPath))
{
    foreach (var e in zip.Entries)
    {
        using var s = e.Open();
        using var ms = new MemoryStream();
        s.CopyTo(ms);
        entries.Add((e.FullName, e.LastWriteTime, ms.ToArray()));
    }
}
var idx = entries.FindIndex(e => e.Name == Entry);
if (idx < 0) { Console.Error.WriteLine($"{Entry} not found in {inPath}"); return 1; }
var rc = Patch(entries[idx].Data, name => entries.Where(e => e.Name == "core/" + name + ".dll").Select(e => e.Data).FirstOrDefault(), out var patched);
if (rc == 3)
{
    if (!string.Equals(inPath, outPath, StringComparison.OrdinalIgnoreCase)) File.Copy(inPath, outPath, overwrite: true);
    return 0;
}
if (rc != 0) return rc;
entries[idx] = (Entry, entries[idx].Time, patched);
var tmp = outPath + ".tmp";
using (var fs = File.Create(tmp))
using (var zip = new ZipArchive(fs, ZipArchiveMode.Create))
{
    foreach (var (name, time, data) in entries)
    {
        var e = zip.CreateEntry(name, CompressionLevel.Optimal);
        e.LastWriteTime = time;
        using var s = e.Open();
        s.Write(data);
    }
}
File.Move(tmp, outPath, overwrite: true);
Console.WriteLine($"wrote {outPath}");
return 0;

// 0 = patched / 3 = already patched / 4 = the assembly is not the one this tool knows
static int Patch(byte[] input, Func<string, byte[]> readAssembly, out byte[] output)
{
    output = null;
    using var asm = AssemblyDefinition.ReadAssembly(new MemoryStream(input), new ReaderParameters { ReadWrite = false, InMemory = true });
    var mod = asm.MainModule;
    var patcher = mod.GetType("Il2CppInterop.HarmonySupport.Il2CppDetourMethodPatcher");
    if (patcher == null) { Console.Error.WriteLine("Il2CppDetourMethodPatcher not found"); return 4; }
    if (patcher.Methods.Any(m => m.Name == HelperName)) { Console.WriteLine("already patched"); return 3; }
    var copyOriginal = patcher.Methods.SingleOrDefault(m => m.Name == "CopyOriginal" && m.HasBody);
    if (copyOriginal == null) { Console.Error.WriteLine("CopyOriginal not found"); return 4; }

    // Definitions come from the assemblies shipped next to this one, so that every reference
    // carries the scope and the signature those assemblies really have.
    var loaded = new List<AssemblyDefinition>();
    TypeDefinition Type(string assembly, string fullName)
    {
        var data = readAssembly(assembly) ?? throw new FileNotFoundException(assembly + ".dll is not next to the assembly to patch");
        var a = AssemblyDefinition.ReadAssembly(new MemoryStream(data), new ReaderParameters { InMemory = true });
        loaded.Add(a);
        return a.MainModule.GetType(fullName) ?? throw new InvalidOperationException(fullName + " not found in " + assembly);
    }
    MethodReference Method(TypeDefinition type, string name, int parameters, string firstParameterType = null) =>
        mod.ImportReference(type.Methods.Single(m => m.Name == name && m.Parameters.Count == parameters
            && (firstParameterType == null || m.Parameters[0].ParameterType.FullName == firstParameterType)));

    try
    {
        var dmdType = Type("MonoMod.Utils", "MonoMod.Utils.DynamicMethodDefinition");
        var methodDefinition = Type("Mono.Cecil", "Mono.Cecil.MethodDefinition");
        var methodBody = Type("Mono.Cecil", "Mono.Cecil.Cil.MethodBody");
        var instruction = Type("Mono.Cecil", "Mono.Cecil.Cil.Instruction");
        var memberReference = Type("Mono.Cecil", "Mono.Cecil.MemberReference");
        var methodReference = Type("Mono.Cecil", "Mono.Cecil.MethodReference");
        var moduleDefinition = Type("Mono.Cecil", "Mono.Cecil.ModuleDefinition");
        var il2cpp = Type("Il2CppInterop.Runtime", "Il2CppInterop.Runtime.IL2CPP");

        var getDefinition = Method(dmdType, "get_Definition", 0);
        var getBody = Method(methodDefinition, "get_Body", 0);
        var getInstructions = Method(methodBody, "get_Instructions", 0);
        var getOperand = Method(instruction, "get_Operand", 0);
        var setOperand = Method(instruction, "set_Operand", 1);
        var getName = Method(memberReference, "get_Name", 0);
        var getModule = Method(memberReference, "get_Module", 0);
        var importMethodBase = Method(moduleDefinition, "ImportReference", 1, "System.Reflection.MethodBase");
        var toPtr = Method(il2cpp, "Il2CppObjectBaseToPtr", 1);
        var toPtrNotNull = il2cpp.Methods.Single(m => m.Name == "Il2CppObjectBaseToPtrNotNull");
        if (toPtr.ReturnType.FullName != toPtrNotNull.ReturnType.FullName
            || toPtr.Parameters[0].ParameterType.FullName != toPtrNotNull.Parameters[0].ParameterType.FullName)
        {
            Console.Error.WriteLine("Il2CppObjectBaseToPtr and Il2CppObjectBaseToPtrNotNull do not have the same signature");
            return 4;
        }

        // System types are written against the core library this module already references.
        var core = mod.TypeSystem.CoreLibrary;
        TypeReference Sys(string ns, string name, bool valueType = false) => new TypeReference(ns, name, mod, core, valueType);
        var iList = Sys("System.Collections", "IList");
        var iCollection = Sys("System.Collections", "ICollection");
        var methodBase = Sys("System.Reflection", "MethodBase");
        var listGetItem = new MethodReference("get_Item", mod.TypeSystem.Object, iList) { HasThis = true };
        listGetItem.Parameters.Add(new ParameterDefinition(mod.TypeSystem.Int32));
        var collectionGetCount = new MethodReference("get_Count", mod.TypeSystem.Int32, iCollection) { HasThis = true };
        var stringEquals = new MethodReference("op_Equality", mod.TypeSystem.Boolean, mod.TypeSystem.String);
        stringEquals.Parameters.Add(new ParameterDefinition(mod.TypeSystem.String));
        stringEquals.Parameters.Add(new ParameterDefinition(mod.TypeSystem.String));
        var getMethodFromHandle = new MethodReference("GetMethodFromHandle", methodBase, methodBase);
        getMethodFromHandle.Parameters.Add(new ParameterDefinition(Sys("System", "RuntimeMethodHandle", valueType: true)));

        // static DynamicMethodDefinition SupernovaAllowNullThis(DynamicMethodDefinition dmd)
        // {
        //     IList instructions = dmd.Definition.Body.Instructions;
        //     for (int i = 0; i < instructions.Count; i++)
        //     {
        //         Instruction instruction = (Instruction) instructions[i];
        //         MethodReference called = instruction.Operand as MethodReference;
        //         if (called != null && called.Name == "Il2CppObjectBaseToPtrNotNull")
        //             instruction.Operand = dmd.Definition.Module.ImportReference(methodof(IL2CPP.Il2CppObjectBaseToPtr));
        //     }
        //     return dmd;
        // }
        var dmdRef = mod.ImportReference(dmdType);
        var helper = new MethodDefinition(HelperName, MethodAttributes.Private | MethodAttributes.Static | MethodAttributes.HideBySig, dmdRef);
        helper.Parameters.Add(new ParameterDefinition("dmd", ParameterAttributes.None, dmdRef));
        var body = helper.Body;
        body.InitLocals = true;
        var instructions = new VariableDefinition(iList);
        var index = new VariableDefinition(mod.TypeSystem.Int32);
        var current = new VariableDefinition(mod.ImportReference(instruction));
        var called = new VariableDefinition(mod.ImportReference(methodReference));
        body.Variables.Add(instructions); body.Variables.Add(index); body.Variables.Add(current); body.Variables.Add(called);
        var il = body.GetILProcessor();
        var loopCheck = il.Create(OpCodes.Ldloc, index);
        var next = il.Create(OpCodes.Ldloc, index);
        var loopBody = il.Create(OpCodes.Ldloc, instructions);

        il.Emit(OpCodes.Ldarg_0);
        il.Emit(OpCodes.Callvirt, getDefinition);
        il.Emit(OpCodes.Callvirt, getBody);
        il.Emit(OpCodes.Callvirt, getInstructions);
        il.Emit(OpCodes.Stloc, instructions);
        il.Emit(OpCodes.Ldc_I4_0);
        il.Emit(OpCodes.Stloc, index);
        il.Emit(OpCodes.Br, loopCheck);

        il.Append(loopBody);                                    // instruction = (Instruction) instructions[i]
        il.Emit(OpCodes.Ldloc, index);
        il.Emit(OpCodes.Callvirt, listGetItem);
        il.Emit(OpCodes.Castclass, mod.ImportReference(instruction));
        il.Emit(OpCodes.Stloc, current);
        il.Emit(OpCodes.Ldloc, current);                        // called = instruction.Operand as MethodReference
        il.Emit(OpCodes.Callvirt, getOperand);
        il.Emit(OpCodes.Isinst, mod.ImportReference(methodReference));
        il.Emit(OpCodes.Stloc, called);
        il.Emit(OpCodes.Ldloc, called);                         // if (called != null
        il.Emit(OpCodes.Brfalse, next);
        il.Emit(OpCodes.Ldloc, called);                         //     && called.Name == "Il2CppObjectBaseToPtrNotNull")
        il.Emit(OpCodes.Callvirt, getName);
        il.Emit(OpCodes.Ldstr, toPtrNotNull.Name);
        il.Emit(OpCodes.Call, stringEquals);
        il.Emit(OpCodes.Brfalse, next);
        il.Emit(OpCodes.Ldloc, current);                        // instruction.Operand = module.ImportReference(...)
        il.Emit(OpCodes.Ldarg_0);
        il.Emit(OpCodes.Callvirt, getDefinition);
        il.Emit(OpCodes.Callvirt, getModule);
        il.Emit(OpCodes.Ldtoken, toPtr);
        il.Emit(OpCodes.Call, getMethodFromHandle);
        il.Emit(OpCodes.Callvirt, importMethodBase);
        il.Emit(OpCodes.Callvirt, setOperand);

        il.Append(next);                                        // i++
        il.Emit(OpCodes.Ldc_I4_1);
        il.Emit(OpCodes.Add);
        il.Emit(OpCodes.Stloc, index);
        il.Append(loopCheck);                                   // i < instructions.Count
        il.Emit(OpCodes.Ldloc, instructions);
        il.Emit(OpCodes.Callvirt, collectionGetCount);
        il.Emit(OpCodes.Blt, loopBody);
        il.Emit(OpCodes.Ldarg_0);
        il.Emit(OpCodes.Ret);
        patcher.Methods.Add(helper);

        // CopyOriginal returns the copy: pass it through the helper on the way out.
        var returns = copyOriginal.Body.Instructions.Where(i => i.OpCode == OpCodes.Ret).ToList();
        var co = copyOriginal.Body.GetILProcessor();
        foreach (var ret in returns) co.InsertBefore(ret, co.Create(OpCodes.Call, helper));
        Console.WriteLine($"patched: helper added, CopyOriginal returns through it at {returns.Count} place(s)");
        if (returns.Count != 1) return 4;

        var ms = new MemoryStream();
        asm.Write(ms);
        output = ms.ToArray();
        return 0;
    }
    finally
    {
        foreach (var a in loaded) a.Dispose();
    }
}
