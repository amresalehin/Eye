package com.amresalehin.emre.files.telegram

import android.content.Context

/**
 * Lightweight, thread-safe dependency container for Emre Telegram Drive.
 * Replaces Hilt/Dagger with zero annotation-processing overhead.
 */
class TelegramDriveGraph private constructor(context: Context) {
    private val appContext = context.applicationContext

    val gateway: TelegramGateway = TdlibTelegramGateway()
    val secureStore: TelegramSecureStore = TelegramSecureStore(appContext)
    val masterPassword: TelegramMasterPassword = TelegramMasterPassword(secureStore)
    val sessionVault: TelegramSessionVault = TelegramSessionVault()
    val database: TelegramDriveDatabase = TelegramDriveDatabase(appContext)
    val streamServer: TelegramStreamServer = TelegramStreamServer(gateway)
    val transferRepository: TelegramTransferRepository = TelegramTransferRepository(
        context = appContext,
        gateway = gateway,
        secureStore = secureStore,
        database = database
    )
    val driveRepository: TelegramDriveRepository = TelegramDriveRepository(
        context = appContext,
        gateway = gateway,
        secureStore = secureStore,
        masterPassword = masterPassword,
        sessionVault = sessionVault,
        database = database,
        transferRepository = transferRepository,
        streamServer = streamServer
    )

    companion object {
        @Volatile
        private var instance: TelegramDriveGraph? = null

        fun get(context: Context): TelegramDriveGraph =
            instance ?: synchronized(this) {
                instance ?: TelegramDriveGraph(context).also { instance = it }
            }
    }
}
