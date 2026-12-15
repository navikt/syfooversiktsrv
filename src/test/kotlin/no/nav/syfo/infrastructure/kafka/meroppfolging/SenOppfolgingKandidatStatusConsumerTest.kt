package no.nav.syfo.infrastructure.kafka.meroppfolging

import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import no.nav.syfo.application.PersonoversiktStatusService
import no.nav.syfo.domain.PersonIdent
import no.nav.syfo.domain.PersonOversiktStatus
import no.nav.syfo.infrastructure.database.queries.createPersonOversiktStatus
import no.nav.syfo.infrastructure.kafka.mockPollConsumerRecords
import no.nav.syfo.infrastructure.kafka.oppfolgingsenfase.KandidatStatusRecord
import no.nav.syfo.infrastructure.kafka.oppfolgingsenfase.SenOppfolgingKandidatStatusConsumer
import no.nav.syfo.infrastructure.kafka.oppfolgingsenfase.Status
import no.nav.syfo.infrastructure.kafka.oppfolgingsenfase.StatusDTO
import no.nav.syfo.testutil.ExternalMockEnvironment
import no.nav.syfo.testutil.UserConstants
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import java.time.OffsetDateTime
import java.util.*
import kotlin.test.assertFailsWith

class SenOppfolgingKandidatStatusConsumerTest {
    private val externalMockEnvironment = ExternalMockEnvironment.instance
    private val database = externalMockEnvironment.database
    private val personOversiktStatusRepository = externalMockEnvironment.personOversiktStatusRepository
    private val kafkaConsumer = mockk<KafkaConsumer<String, KandidatStatusRecord>>()
    private val personoversiktStatusService = externalMockEnvironment.personoversiktStatusService

    private val senOppfolgingKandidatStatusConsumer = SenOppfolgingKandidatStatusConsumer(
        personoversiktStatusService = personoversiktStatusService,
    )

    private val kandidatStatusRecord = KandidatStatusRecord(
        uuid = UUID.randomUUID(),
        createdAt = OffsetDateTime.now(),
        personident = UserConstants.ARBEIDSTAKER_FNR,
        status = StatusDTO(
            value = Status.KANDIDAT,
            isActive = true,
        ),
    )

    @BeforeEach
    fun setUp() {
        every { kafkaConsumer.commitSync() } returns Unit
    }

    @AfterEach
    fun tearDown() {
        database.resetDatabase()
        clearMocks(kafkaConsumer)
    }

    @Test
    fun `Consumes sen oppfolging kandidat status and creates personoversikt status`() {
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusRecord,
            topic = SenOppfolgingKandidatStatusConsumer.SEN_OPPFOLGING_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { senOppfolgingKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) {
            kafkaConsumer.commitSync()
        }
        val pPersonstatus = personOversiktStatusRepository.getPersonOversiktStatus(PersonIdent(UserConstants.ARBEIDSTAKER_FNR))
        assertNotNull(pPersonstatus)
        assertEquals(kandidatStatusRecord.personident, pPersonstatus!!.fnr)
        assertTrue(pPersonstatus.isAktivSenOppfolgingKandidat)
    }

    @Test
    fun `Consumes sen oppfolging kandidat status and updates personoversikt status`() {
        val personoversiktStatus = PersonOversiktStatus(fnr = UserConstants.ARBEIDSTAKER_FNR)
        database.connection.use { connection ->
            connection.createPersonOversiktStatus(
                commit = true,
                personOversiktStatus = personoversiktStatus,
            )
        }

        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusRecord,
            topic = SenOppfolgingKandidatStatusConsumer.SEN_OPPFOLGING_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { senOppfolgingKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) {
            kafkaConsumer.commitSync()
        }
        val updatedPersonstatus = personOversiktStatusRepository.getPersonOversiktStatus(PersonIdent(UserConstants.ARBEIDSTAKER_FNR))
        assertNotNull(updatedPersonstatus)
        assertEquals(kandidatStatusRecord.personident, updatedPersonstatus!!.fnr)
        assertTrue(updatedPersonstatus.isAktivSenOppfolgingKandidat)
    }

    @Test
    fun `Consumes sen oppfolging kandidat status FERDIGBEHANDLET and updates personoversikt status`() {
        val kandidatStatusFerdigbehandletRecord = KandidatStatusRecord(
            uuid = UUID.randomUUID(),
            createdAt = OffsetDateTime.now(),
            personident = UserConstants.ARBEIDSTAKER_FNR,
            status = StatusDTO(
                value = Status.FERDIGBEHANDLET,
                isActive = false,
            ),
        )
        val personoversiktStatus = PersonOversiktStatus(fnr = UserConstants.ARBEIDSTAKER_FNR)
        database.connection.use { connection ->
            connection.createPersonOversiktStatus(
                commit = true,
                personOversiktStatus = personoversiktStatus,
            )
        }

        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusFerdigbehandletRecord,
            topic = SenOppfolgingKandidatStatusConsumer.SEN_OPPFOLGING_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { senOppfolgingKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) {
            kafkaConsumer.commitSync()
        }
        val updatedPersonstatus = personOversiktStatusRepository.getPersonOversiktStatus(PersonIdent(UserConstants.ARBEIDSTAKER_FNR))
        assertNotNull(updatedPersonstatus)
        assertEquals(kandidatStatusFerdigbehandletRecord.personident, updatedPersonstatus!!.fnr)
        assertFalse(updatedPersonstatus.isAktivSenOppfolgingKandidat)
    }

    @Test
    fun `Does not commit offset when updating personoversikt status fails`() {
        val failure = RuntimeException("Database update failed")
        val failingService = mockk<PersonoversiktStatusService>()
        every {
            failingService.upsertSenOppfolgingKandidat(
                personident = PersonIdent(kandidatStatusRecord.personident),
                isAktivKandidat = true,
            )
        } returns Result.failure(failure)
        val consumer = SenOppfolgingKandidatStatusConsumer(failingService)
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusRecord,
            topic = SenOppfolgingKandidatStatusConsumer.SEN_OPPFOLGING_KANDIDAT_STATUS_TOPIC,
        )

        val thrown = assertFailsWith<RuntimeException> {
            runBlocking { consumer.pollAndProcessRecords(kafkaConsumer) }
        }

        assertEquals(failure, thrown)
        verify(exactly = 0) { kafkaConsumer.commitSync() }
    }
}
