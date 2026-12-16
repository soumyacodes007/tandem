package dev.tandem.app.runtime

import dev.tandem.agent.ActionModel
import dev.tandem.agent.ModelRequest
import dev.tandem.llm.ModelException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Stands in until a model is set up; short local commands still work without it. */
class MissingKeyModel(private val reason: String) : ActionModel {
    override fun stream(request: ModelRequest): Flow<String> = flow { throw ModelException(reason) }
}
