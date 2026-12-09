package com.chaomixian.vflow.services

internal fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"
