// Exercises, outside the game, the hooking scheme of the Supernova patch to Reactor's MethodRpc:
// a Harmony prefix that "sends" instead of running the body, and a handler that runs the body.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using HarmonyLib;

public class Net { public string Name = "obj"; public void InstanceRpc(int a, string b) { Log.Add($"body:instance:{Name}:{a}:{b}"); } }

public static class Log { public static List<string> Lines = new(); public static void Add(string s) => Lines.Add(s); }

public static class Rpcs
{
    public static void StaticRpc(Net target, int value, string text) { Log.Add($"body:static:{target.Name}:{value}:{text}"); }
    public static IEnumerator CoRpc(Net target, int value) { Log.Add($"body:co:{value}"); yield break; }
    public static void Outer(Net target) { Log.Add("body:outer"); Inner(target, 5); }
    public static void Inner(Net target, int n) { Log.Add($"body:inner:{n}"); }
    public static void Recursive(Net target, int n) { Log.Add($"body:rec:{n}"); if (n > 0) Recursive(target, n - 1); }
}

public class FakeRpc
{
    private static readonly Dictionary<MethodBase, FakeRpc> Hooked = new();
    private static readonly Harmony Harmony = new("test.methodrpc");
    [ThreadStatic] private static MethodBase? _passThrough;
    private readonly MethodInfo _method;
    public readonly Func<Net, object[], object?> Handle;

    public FakeRpc(MethodInfo method)
    {
        _method = method;
        var isStatic = method.IsStatic;
        lock (Hooked) Hooked[method] = this;
        Harmony.Patch(method, prefix: new HarmonyMethod(AccessTools.Method(typeof(FakeRpc), nameof(SenderPrefix))));
        Handle = (net, args) =>
        {
            var target = isStatic ? null : net;
            var fullArgs = isStatic ? args.Prepend(net).ToArray() : args;
            _passThrough = method;
            try { return method.Invoke(target, fullArgs); }
            finally { _passThrough = null; }
        };
    }

    public void Send(Net net, object[] args) => Log.Add($"send:{_method.Name}:{net.Name}:{string.Join(",", args)}");

    private static bool SenderPrefix(MethodBase __originalMethod, object? __instance, object[] __args)
    {
        if (_passThrough != null && _passThrough.Equals(__originalMethod)) { _passThrough = null; return true; }
        FakeRpc? rpc;
        lock (Hooked) Hooked.TryGetValue(__originalMethod, out rpc);
        if (rpc == null) return true;
        if (__originalMethod.IsStatic) rpc.Send((Net) __args[0], __args.Skip(1).ToArray());
        else rpc.Send((Net) __instance!, (object[]) __args.Clone());
        return false;
    }
}

public static class Program
{
    private static int _failures;
    private static void Expect(string what, params string[] expected)
    {
        var ok = Log.Lines.SequenceEqual(expected);
        Console.WriteLine($"{(ok ? "PASS" : "FAIL")}  {what}: [{string.Join(" | ", Log.Lines)}]");
        if (!ok) { _failures++; Console.WriteLine($"      expected [{string.Join(" | ", expected)}]"); }
        Log.Lines.Clear();
    }

    public static int Main()
    {
        Console.WriteLine("Harmony " + typeof(Harmony).Assembly.GetName().Version + " on " + System.Runtime.InteropServices.RuntimeInformation.FrameworkDescription);
        var n = new Net();
        var stat = new FakeRpc(AccessTools.Method(typeof(Rpcs), nameof(Rpcs.StaticRpc)));
        var co = new FakeRpc(AccessTools.Method(typeof(Rpcs), nameof(Rpcs.CoRpc)));
        var inst = new FakeRpc(AccessTools.Method(typeof(Net), nameof(Net.InstanceRpc)));
        var outer = new FakeRpc(AccessTools.Method(typeof(Rpcs), nameof(Rpcs.Outer)));
        var inner = new FakeRpc(AccessTools.Method(typeof(Rpcs), nameof(Rpcs.Inner)));
        var rec = new FakeRpc(AccessTools.Method(typeof(Rpcs), nameof(Rpcs.Recursive)));

        Rpcs.StaticRpc(n, 3, "x");
        Expect("calling a static rpc sends it and skips the body", "send:StaticRpc:obj:3,x");

        stat.Handle(n, new object[] { 3, "x" });
        Expect("handling a static rpc runs the body", "body:static:obj:3:x");

        Rpcs.StaticRpc(n, 4, "y");
        Expect("the next call sends again", "send:StaticRpc:obj:4,y");

        var r = Rpcs.CoRpc(n, 1);
        Expect("a coroutine rpc call returns null and sends", "send:CoRpc:obj:1");
        if (r != null) { _failures++; Console.WriteLine("FAIL  coroutine rpc call should return null"); }
        var e = co.Handle(n, new object[] { 2 }) as IEnumerator;
        e?.MoveNext();
        Expect("handling a coroutine rpc returns its enumerator", "body:co:2");

        n.InstanceRpc(7, "z");
        Expect("calling an instance rpc sends it", "send:InstanceRpc:obj:7,z");
        inst.Handle(n, new object[] { 7, "z" });
        Expect("handling an instance rpc runs the body", "body:instance:obj:7:z");

        outer.Handle(n, Array.Empty<object>());
        Expect("an rpc called from inside a handled body is sent, not run", "body:outer", "send:Inner:obj:5");

        rec.Handle(n, new object[] { 2 });
        Expect("a handled body calling its own rpc sends the inner call", "body:rec:2", "send:Recursive:obj:1");

        Console.WriteLine(_failures == 0 ? "ALL PASS" : $"{_failures} FAILURE(S)");
        return _failures;
    }
}
