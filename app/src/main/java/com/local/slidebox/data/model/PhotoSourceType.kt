package com.local.slidebox.data.model

enum class PhotoSourceType {
    RECENT,
    ALL,
    UNCATEGORIZED,
    ALBUM;

    companion object {
        fun fromRoute(value: String?): PhotoSourceType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: RECENT
    }
}
