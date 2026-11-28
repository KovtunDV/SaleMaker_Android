package ru.kovtun.salemaker

import android.app.Application
import android.util.Log
import java.io.File

/** Пишем необработанные исключения в файл: при следующем запуске покажем текст. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                File(filesDir, "last_crash.txt").writeText(
                    "поток: ${thread.name}\n\n" + Log.getStackTraceString(error)
                )
            } catch (e: Exception) {
                Log.e("SaleMaker", "cannot save crash", e)
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
