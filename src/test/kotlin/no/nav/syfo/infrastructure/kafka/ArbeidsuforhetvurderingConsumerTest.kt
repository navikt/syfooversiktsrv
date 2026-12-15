package no.nav.syfo.infrastructure.kafka

import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import no.nav.syfo.application.PersonoversiktStatusService
import no.nav.syfo.domain.PersonIdent
import no.nav.syfo.domain.PersonOversiktStatus
import no.nav.syfo.infrastructure.database.queries.createPersonOversiktStatus
import no.nav.syfo.testutil.ExternalMockEnvironment
import no.nav.syfo.testutil.UserConstants
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.*
import kotlin.test.assertFailsWith

class ArbeidsuforhetvurderingConsumerTest {
    private val externalMockEnvironment = ExternalMockEnvironment.instance
    private val database = externalMockEnvironment.database
    private val personOversiktStatusRepository = externalMockEnvironment.personOversiktStatusRepository
    private val kafkaConsumer = mockk<KafkaConsumer<String, ArbeidsuforhetvurderingRecord>>()
    private val personoversiktStatusService = externalMockEnvironment.personoversiktStatusService

    private val arbeidsuforhetvurderingConsumer = ArbeidsuforhetvurderingConsumer(
        personoversiktStatusService = personoversiktStatusService,
    )

    @BeforeEach
    fun setUp() {
        database.resetDatabase()
        every { kafkaConsumer.commitSync() } returns Unit
    }

    @AfterEach
    fun tearDown() {
        database.resetDatabase()
        clearMocks(kafkaConsumer)
    }

    @Test
    fun `Consumes arbeidsuforhet vurdering and updates personoversikt status`() {
        val personoversiktStatus =
            PersonOversiktStatus(fnr = UserConstants.ARBEIDSTAKER_FNR, isAktivArbeidsuforhetvurdering = true)
        database.connection.use { connection ->
            connection.createPersonOversiktStatus(
                commit = true,
                personOversiktStatus = personoversiktStatus,
            )
        }

        val arbeidsuforhetvurderingRecord = generateArbeidsvurderingRecord(
            personIdent = PersonIdent(UserConstants.ARBEIDSTAKER_FNR),
        )
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = arbeidsuforhetvurderingRecord,
            topic = "teamsykefravr.arbeidsuforhet-vurdering",
        )

        runBlocking {
            arbeidsuforhetvurderingConsumer.pollAndProcessRecords(kafkaConsumer = kafkaConsumer)
        }

        verify(exactly = 1) {
            kafkaConsumer.commitSync()
        }
        val updatedPersonstatus = personOversiktStatusRepository.getPersonOversiktStatus(PersonIdent(UserConstants.ARBEIDSTAKER_FNR))
        assertNotNull(updatedPersonstatus)
        assertEquals(arbeidsuforhetvurderingRecord.personident, updatedPersonstatus!!.fnr)

        assertNotEquals(personoversiktStatus.isAktivArbeidsuforhetvurdering, updatedPersonstatus.isAktivArbeidsuforhetvurdering)
        assertFalse(updatedPersonstatus.isAktivArbeidsuforhetvurdering)
    }

    @Test
    fun `Does not commit offset when updating personoversikt status fails`() {
        val failure = RuntimeException("Database update failed")
        val failingService = mockk<PersonoversiktStatusService>()
        val record = generateArbeidsvurderingRecord(PersonIdent(UserConstants.ARBEIDSTAKER_FNR))
        every {
            failingService.updateArbeidsuforhetvurderingStatus(
                personident = PersonIdent(record.personident),
                isAktivVurdering = false,
            )
        } returns Result.failure(failure)
        val consumer = ArbeidsuforhetvurderingConsumer(failingService)
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = record,
            topic = "teamsykefravr.arbeidsuforhet-vurdering",
        )

        val thrown = assertFailsWith<RuntimeException> {
            runBlocking { consumer.pollAndProcessRecords(kafkaConsumer) }
        }

        assertEquals(failure, thrown)
        verify(exactly = 0) { kafkaConsumer.commitSync() }
    }
}

private fun generateArbeidsvurderingRecord(
    personIdent: PersonIdent,
): ArbeidsuforhetvurderingRecord = ArbeidsuforhetvurderingRecord(
    uuid = UUID.randomUUID(),
    personident = personIdent.value,
    isFinal = true,
)
