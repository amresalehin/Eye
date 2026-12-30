package com.amresalehin.emre.files.telegram

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterIsInstance
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi

/**
 * Abstraction over TDLib [Client] so unit tests and unsupported-ABI builds fail gracefully.
 */
interface TelegramGateway {
    val isAvailable: Boolean
    val unavailableReason: String?
    val updates: Flow<TdApi.Object>
    val fileUpdates: Flow<TdApi.UpdateFile>

    fun send(
        function: TdApi.Function<out TdApi.Object>,
        resultHandler: (TdApi.Object) -> Unit = {}
    )
}

class TdlibTelegramGateway : TelegramGateway {
    private val _updates = MutableSharedFlow<TdApi.Object>(extraBufferCapacity = 4096)
    override val updates: Flow<TdApi.Object> = _updates.asSharedFlow()
    override val fileUpdates: Flow<TdApi.UpdateFile> = updates.filterIsInstance()

    private var client: Client? = null
    override var unavailableReason: String? = null
        private set

    override val isAvailable: Boolean
        get() = client != null

    init {
        try {
            System.loadLibrary("tdjni")
            Client.execute(TdApi.SetLogVerbosityLevel(1))
            client = Client.create(
                { update -> _updates.tryEmit(update) },
                null,
                null
            )
            Log.d(TAG, "TDLib native library loaded and client initialized")
        } catch (e: UnsatisfiedLinkError) {
            unavailableReason = "TDLib native library (libtdjni.so) is not available for this device ABI."
            Log.e(TAG, unavailableReason, e)
        } catch (e: Throwable) {
            unavailableReason = "Failed to initialize TDLib: ${e.message ?: e::class.java.simpleName}"
            Log.e(TAG, unavailableReason, e)
        }
    }

    override fun send(
        function: TdApi.Function<out TdApi.Object>,
        resultHandler: (TdApi.Object) -> Unit
    ) {
        val current = client
        if (current != null) {
            current.send(function) { obj -> resultHandler(obj) }
        } else {
            resultHandler(TdApi.Error(500, unavailableReason ?: "TDLib client is unavailable"))
        }
    }

    companion object {
        private const val TAG = "TdlibTelegramGateway"
    }
}
