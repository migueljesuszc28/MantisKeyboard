package com.example.mantiskeyboard.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class TextShortcut(
    val id: String = UUID.randomUUID().toString(),
    val trigger: String,
    val expansion: String,
    val createdAt: Long = System.currentTimeMillis()
)
