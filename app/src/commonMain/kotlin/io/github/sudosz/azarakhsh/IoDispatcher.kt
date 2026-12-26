package io.github.sudosz.azarakhsh

import kotlinx.coroutines.CoroutineDispatcher

/** Platform I/O dispatcher: Dispatchers.IO on JVM/Android, Dispatchers.Default on iOS. */
internal expect val ioDispatcher: CoroutineDispatcher
