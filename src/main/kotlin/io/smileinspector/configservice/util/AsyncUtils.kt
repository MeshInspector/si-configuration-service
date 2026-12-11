package io.smileinspector.configservice.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.slf4j.MDCContext
import kotlinx.coroutines.withContext

suspend inline fun <T> withIoAndMdc(noinline block: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.IO + MDCContext(), block)
