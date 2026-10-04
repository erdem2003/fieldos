package com.fieldos

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform