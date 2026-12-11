package com.capalot.videolist

import android.net.Uri

data class VideoItem(
    val uri: Uri,
    val path: String,
    val name: String,
    val folder: String,
    val duration: Long,     // ms
    val size: Long,
    val dateAdded: Long     // secondes
)
