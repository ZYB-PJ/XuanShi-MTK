package com.xuanshi.mtk

import android.app.Application
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import okio.Path.Companion.toPath
import java.io.File

class MtkForgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val keyDir = File(filesDir, "adb").apply { mkdirs() }
        KadbCert.configure(
            OkioFilePrivateKeyStore(File(keyDir, "kadb_key.pem").absolutePath.toPath()),
        )
    }
}
