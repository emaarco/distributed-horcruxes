package io.miragon.example.adapter.out.outbox

data class ProcessMessage(
    val messageName: String,
    val correlationKey: String,
    val variables: Map<String, String>,
)
