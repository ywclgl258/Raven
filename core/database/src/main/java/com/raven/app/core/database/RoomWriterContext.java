package com.raven.app.core.database;

import androidx.room.RoomDatabase;
import androidx.room.RoomDatabaseKt;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.jvm.functions.Function1;

/**
 * Room 2.8.5 exposes the writer coroutine context separately from begin/end only
 * in its JVM ABI (Kotlin internal). An executor alone lacks Room's transaction
 * element and deadlocks a nested suspending @Transaction DAO. withTransaction
 * would also open a second, Kotlin-controlled transaction. Keep this dependency
 * compile-time checked and rerun PersonalDataRetentionRoomTest on Room upgrades.
 */
final class RoomWriterContext {
    private RoomWriterContext() {}

    static <T> Object run(
            RoomDatabase database,
            Function1<CoroutineContext, T> work,
            Continuation<? super T> completion
    ) {
        return RoomDatabaseKt.<T>withTransactionContext(
                database, continuation -> work.invoke(continuation.getContext()), completion);
    }
}
