package dev.tandem.llm

import java.io.IOException

/** The model API refused or broke off a request. The message is safe to show the user. */
class ModelException(message: String, val status: Int? = null) : IOException(message)
