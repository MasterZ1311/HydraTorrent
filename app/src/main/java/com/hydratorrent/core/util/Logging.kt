package com.hydratorrent.core.util

import android.util.Log

enum class LogCategory {
    BENCODE,
    METAINFO,
    TRACKER,
    PEER,
    PIECE,
    STORAGE,
    ENGINE,
    SERVICE,
    DHT,
    NETWORK
}

object Lg {
    var isDebugEnabled: Boolean = true

    fun d(category: LogCategory, message: String) {
        if (isDebugEnabled) {
            try {
                Log.d("hydratorrent/${category.name}", message)
            } catch (e: Throwable) {
                println("[DEBUG] hydratorrent/${category.name}: $message")
            }
        }
    }

    fun i(category: LogCategory, message: String) {
        try {
            Log.i("hydratorrent/${category.name}", message)
        } catch (e: Throwable) {
            println("[INFO] hydratorrent/${category.name}: $message")
        }
    }

    fun w(category: LogCategory, message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.w("hydratorrent/${category.name}", message, throwable)
            } else {
                Log.w("hydratorrent/${category.name}", message)
            }
        } catch (e: Throwable) {
            println("[WARN] hydratorrent/${category.name}: $message ${throwable?.message ?: ""}")
        }
    }

    fun e(category: LogCategory, message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.e("hydratorrent/${category.name}", message, throwable)
            } else {
                Log.e("hydratorrent/${category.name}", message)
            }
        } catch (e: Throwable) {
            println("[ERROR] hydratorrent/${category.name}: $message ${throwable?.message ?: ""}")
        }
    }
}
