package com.raven.app.core.common

import java.util.function.BiFunction

/** Loaded by the service's APK class loader. Never gives the updated worker a host parser dispatcher. */
object WorkerInterpreter {
    @JvmStatic private external fun install(module: ByteArray): Boolean
    @JvmStatic private external fun invoke(input: ByteArray, kind: Int, arg: Long, limit: Int, asc: Int): ByteArray?

    fun open(module: ByteArray): BiFunction<ByteArray, LongArray, ByteArray?> {
        System.loadLibrary(ravenJniLibraryName())
        check(install(module)) { "Invalid or duplicate site parser module" }
        return BiFunction { input, args ->
            require(args.size == 4)
            invoke(input, args[0].toInt(), args[1], args[2].toInt(), args[3].toInt())
        }
    }
}
