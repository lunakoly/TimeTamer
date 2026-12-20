package org.lunakoly.timetamer.env

import kotlinx.serialization.serializer

class EnvironmentVariableDecoder : MapDecoder(System.getenv())

inline fun <reified T> decodeFromSystemProperties(): T =
    serializer<T>().deserialize(EnvironmentVariableDecoder())
