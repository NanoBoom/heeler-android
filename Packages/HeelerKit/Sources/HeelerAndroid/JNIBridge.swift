#if os(Android)
import CHeelerAndroid
import Dispatch
import Foundation

// The JNI surface of android/BRIDGE.md: `dev.heeler.android.core.HeelerCore`,
// a Kotlin `object` whose `external fun`s land here. Every function hops onto
// the main queue (drained by the UI thread's Looper), where the bridge runs;
// events go back to the Kotlin listener on that same thread.
//
// Strings cross as UTF-16 (`GetStringRegion`/`NewString`): JNI's "UTF" calls
// speak Modified UTF-8, which mangles characters outside the BMP.

/// The Kotlin listener and the JVM, kept from `start` for the life of the process.
private struct Listener: @unchecked Sendable {
    let vm: UnsafeMutablePointer<JavaVM?>
    let object: jobject
    let onEvent: jmethodID
    let onTerminalOutput: jmethodID
    let onChatDelta: jmethodID
}

@MainActor private var bridge: HeelerBridge?
@MainActor private var listener: Listener?

// Kotlin: external fun start(configJson: String, listener: HeelerListener): Int
// Call on the main thread. Returns 0, or a negative code (BRIDGE.md). A later
// call keeps the running bridge, takes the new listener and sends it the
// current state, so an activity that is created again can call it again.
@_cdecl("Java_dev_heeler_android_core_HeelerCore_start")
public func heelerCoreStart(
    _ env: UnsafeMutablePointer<JNIEnv?>?, _ this: jobject?, _ config: jstring?, _ kotlinListener: jobject?
) -> jint {
    guard let env, let functions = env.pointee?.pointee, let kotlinListener else { return -10 }
    _ = heeler_redirect_stdio_to_logcat()
    let attached = heeler_attach_main_queue_to_looper()
    guard attached == 0 else { return jint(attached) }
    var vm: UnsafeMutablePointer<JavaVM?>?
    guard functions.GetJavaVM(env, &vm) == JNI_OK, let vm,
        let global = functions.NewGlobalRef(env, kotlinListener),
        let type = functions.GetObjectClass(env, kotlinListener),
        let onEvent = functions.GetMethodID(env, type, "onEvent", "(Ljava/lang/String;)V"),
        let onTerminalOutput = functions.GetMethodID(env, type, "onTerminalOutput", "(I[B)V"),
        let onChatDelta = functions.GetMethodID(env, type, "onChatDelta", "(I[B)V")
    else {
        clearException(env)
        return -11
    }
    functions.DeleteLocalRef(env, type)
    let installed = Listener(
        vm: vm, object: global, onEvent: onEvent, onTerminalOutput: onTerminalOutput, onChatDelta: onChatDelta)
    let configuration = string(env, config)
    DispatchQueue.main.async {
        MainActor.assumeIsolated {
            let previous = listener
            listener = installed
            if let previous { release(previous) }
            if let bridge {
                bridge.announce()
            } else {
                bridge = HeelerBridge(configurationJSON: configuration) { output in
                    deliver(output)
                }
            }
        }
    }
    return 0
}

// Kotlin: external fun send(commandJson: String)
@_cdecl("Java_dev_heeler_android_core_HeelerCore_send")
public func heelerCoreSend(_ env: UnsafeMutablePointer<JNIEnv?>?, _ this: jobject?, _ command: jstring?) {
    guard let env else { return }
    let json = string(env, command)
    DispatchQueue.main.async {
        MainActor.assumeIsolated { bridge?.receive(json) }
    }
}

// Kotlin: external fun terminalInput(terminalId: Int, bytes: ByteArray)
@_cdecl("Java_dev_heeler_android_core_HeelerCore_terminalInput")
public func heelerCoreTerminalInput(
    _ env: UnsafeMutablePointer<JNIEnv?>?, _ this: jobject?, _ terminal: jint, _ bytes: jbyteArray?
) {
    guard let env, let functions = env.pointee?.pointee, let bytes else { return }
    let count = Int(functions.GetArrayLength(env, bytes))
    var data = Data(count: count)
    data.withUnsafeMutableBytes { buffer in
        guard let base = buffer.baseAddress else { return }
        functions.GetByteArrayRegion(env, bytes, 0, jsize(count), base.assumingMemoryBound(to: jbyte.self))
    }
    let id = Int(terminal)
    DispatchQueue.main.async {
        MainActor.assumeIsolated { bridge?.terminalInput(id, data) }
    }
}

// Kotlin: external fun terminalResize(terminalId: Int, columns: Int, rows: Int)
@_cdecl("Java_dev_heeler_android_core_HeelerCore_terminalResize")
public func heelerCoreTerminalResize(
    _ env: UnsafeMutablePointer<JNIEnv?>?, _ this: jobject?, _ terminal: jint, _ columns: jint, _ rows: jint
) {
    let id = Int(terminal), columns = Int(columns), rows = Int(rows)
    DispatchQueue.main.async {
        MainActor.assumeIsolated { bridge?.terminalResize(id, columns: columns, rows: rows) }
    }
}

/// Calls the Kotlin listener. Runs on the main thread, which the JVM already
/// knows; every local reference is deleted here because a Looper callback has
/// no Java frame that would free them.
@MainActor private func deliver(_ output: HeelerBridge.Output) {
    guard let listener else { return }
    var raw: UnsafeMutableRawPointer?
    guard let invoke = listener.vm.pointee?.pointee,
        invoke.GetEnv(listener.vm, &raw, jint(JNI_VERSION_1_6)) == JNI_OK,
        let env = raw?.assumingMemoryBound(to: JNIEnv?.self),
        let functions = env.pointee?.pointee
    else { return }
    switch output {
    case .event(let json):
        let units = Array(json.utf16)
        let text = units.withUnsafeBufferPointer { functions.NewString(env, $0.baseAddress, jsize($0.count)) }
        guard let text else { return clearException(env) }
        var arguments = [jvalue(l: text)]
        functions.CallVoidMethodA(env, listener.object, listener.onEvent, &arguments)
        functions.DeleteLocalRef(env, text)
    case .terminalOutput(let id, let data):
        guard let array = functions.NewByteArray(env, jsize(data.count)) else { return clearException(env) }
        data.withUnsafeBytes { buffer in
            guard let base = buffer.baseAddress else { return }
            functions.SetByteArrayRegion(env, array, 0, jsize(data.count), base.assumingMemoryBound(to: jbyte.self))
        }
        var arguments = [jvalue(i: jint(id)), jvalue(l: array)]
        functions.CallVoidMethodA(env, listener.object, listener.onTerminalOutput, &arguments)
        functions.DeleteLocalRef(env, array)
    case .chatDelta(let id, let data):
        guard let array = functions.NewByteArray(env, jsize(data.count)) else { return clearException(env) }
        data.withUnsafeBytes { buffer in
            guard let base = buffer.baseAddress else { return }
            functions.SetByteArrayRegion(env, array, 0, jsize(data.count), base.assumingMemoryBound(to: jbyte.self))
        }
        var arguments = [jvalue(i: jint(id)), jvalue(l: array)]
        functions.CallVoidMethodA(env, listener.object, listener.onChatDelta, &arguments)
        functions.DeleteLocalRef(env, array)
    }
    clearException(env)
}

@MainActor private func release(_ old: Listener) {
    var raw: UnsafeMutableRawPointer?
    guard let invoke = old.vm.pointee?.pointee,
        invoke.GetEnv(old.vm, &raw, jint(JNI_VERSION_1_6)) == JNI_OK,
        let env = raw?.assumingMemoryBound(to: JNIEnv?.self),
        let functions = env.pointee?.pointee
    else { return }
    functions.DeleteGlobalRef(env, old.object)
}

/// A listener that threw leaves an exception pending, and the next JNI call
/// would abort the process. Log it and go on.
private func clearException(_ env: UnsafeMutablePointer<JNIEnv?>) {
    guard let functions = env.pointee?.pointee, functions.ExceptionCheck(env) != 0 else { return }
    functions.ExceptionDescribe(env)
    functions.ExceptionClear(env)
}

private func string(_ env: UnsafeMutablePointer<JNIEnv?>, _ value: jstring?) -> String {
    guard let value, let functions = env.pointee?.pointee else { return "" }
    let count = functions.GetStringLength(env, value)
    var units = [jchar](repeating: 0, count: Int(count))
    units.withUnsafeMutableBufferPointer { functions.GetStringRegion(env, value, 0, count, $0.baseAddress) }
    return String(decoding: units, as: UTF16.self)
}
#endif
