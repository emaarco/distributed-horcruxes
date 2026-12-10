package io.miragon.example.adapter.out.outbox

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NamastackOutboxSchemaTest {

    @Test
    fun `namastack postgres schema still matches the snapshot our migrations are based on`() {
        val librarySchema = readClasspathResource("schema/postgres/outbox-tables.sql")
        val snapshotSchema = readClasspathResource("namastack/outbox-tables.postgres.sql")

        assertEquals(
            snapshotSchema,
            librarySchema,
            "namastack-outbox changed its Postgres schema: add a new Flyway migration in " +
                "src/main/resources/db/migration with the difference, then update the snapshot " +
                "src/test/resources/namastack/outbox-tables.postgres.sql to the new library script."
        )
    }

    private fun readClasspathResource(path: String): String {
        val resource = javaClass.classLoader.getResource(path) ?: error("Classpath resource $path not found")
        return resource.readText()
    }
}
