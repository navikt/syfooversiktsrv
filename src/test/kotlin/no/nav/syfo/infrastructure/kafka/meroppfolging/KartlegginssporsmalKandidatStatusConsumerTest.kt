package no.nav.syfo.infrastructure.kafka.meroppfolging

import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import no.nav.syfo.application.PersonoversiktStatusService
import no.nav.syfo.domain.PersonIdent
import no.nav.syfo.domain.PersonOversiktStatus
import no.nav.syfo.infrastructure.kafka.kartleggingssporsmal.KartleggingssporsmalKandidatStatusConsumer
import no.nav.syfo.infrastructure.kafka.kartleggingssporsmal.KartleggingssporsmalKandidatStatusRecord
import no.nav.syfo.infrastructure.kafka.mockPollConsumerRecords
import no.nav.syfo.testutil.ExternalMockEnvironment
import no.nav.syfo.testutil.UserConstants.ARBEIDSTAKER_FNR
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import java.time.OffsetDateTime
import java.util.*
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class KartlegginssporsmalKandidatStatusConsumerTest {
    private val externalMockEnvironment = ExternalMockEnvironment.instance
    private val database = externalMockEnvironment.database
    private val kafkaConsumer = mockk<KafkaConsumer<String, KartleggingssporsmalKandidatStatusRecord>>()
    private val personoversiktStatusService = externalMockEnvironment.personoversiktStatusService
    private val personOversiktStatusRepository = externalMockEnvironment.personOversiktStatusRepository

    private val kartleggingssporsmalKandidatStatusConsumer = KartleggingssporsmalKandidatStatusConsumer(
        personoversiktStatusService = personoversiktStatusService,
    )

    private val kandidatStatusSvarMottattRecord = KartleggingssporsmalKandidatStatusRecord(
        kandidatUuid = UUID.randomUUID(),
        createdAt = OffsetDateTime.now(),
        personident = ARBEIDSTAKER_FNR,
        status = "SVAR_MOTTATT",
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
    fun `Consumes kartleggingssporsmal kandidatstatus and creates new personstatus`() {
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusSvarMottattRecord,
            topic = KartleggingssporsmalKandidatStatusConsumer.KARTLEGGINGSSPORSMAL_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { kartleggingssporsmalKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) { kafkaConsumer.commitSync() }
        val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
            personident = PersonIdent(ARBEIDSTAKER_FNR),
        )
        assertNotNull(personstatus)
        assertEquals(kandidatStatusSvarMottattRecord.personident, personstatus.fnr)
        assertTrue(personstatus.isAktivKartleggingssporsmalVurdering)
    }

    @Test
    fun `Consumes kartleggingssporsmal kandidatstatus and updates existing personstatus`() {
        val personoversiktStatus = PersonOversiktStatus(fnr = ARBEIDSTAKER_FNR)
        personOversiktStatusRepository.createPersonOversiktStatus(personoversiktStatus)

        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusSvarMottattRecord,
            topic = KartleggingssporsmalKandidatStatusConsumer.KARTLEGGINGSSPORSMAL_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { kartleggingssporsmalKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) { kafkaConsumer.commitSync() }
        val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
            personident = PersonIdent(ARBEIDSTAKER_FNR),
        )
        assertNotNull(personstatus)
        assertEquals(kandidatStatusSvarMottattRecord.personident, personstatus.fnr)
        assertTrue(personstatus.isAktivKartleggingssporsmalVurdering)
    }

    @Test
    fun `Consumes kartleggingssporsmal kandidatstatus KANDIDAT, and personstatus is still not true`() {
        val kandidatStatusKandidatRecord = kandidatStatusSvarMottattRecord.copy(
            status = "KANDIDAT",
        )
        val personoversiktStatus = PersonOversiktStatus(fnr = ARBEIDSTAKER_FNR)
        personOversiktStatusRepository.createPersonOversiktStatus(personoversiktStatus)

        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusKandidatRecord,
            topic = KartleggingssporsmalKandidatStatusConsumer.KARTLEGGINGSSPORSMAL_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { kartleggingssporsmalKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) { kafkaConsumer.commitSync() }

        val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
            personident = PersonIdent(ARBEIDSTAKER_FNR),
        )
        assertNotNull(personstatus)
        assertEquals(kandidatStatusSvarMottattRecord.personident, personstatus.fnr)
        assertFalse(personstatus.isAktivKartleggingssporsmalVurdering)
    }

    @Test
    fun `Consumes kartleggingssporsmal kandidatstatus FERDIGBEHANDLET and updates personoversikt status from true to false`() {
        val kandidatStatusFerdigbehandletRecord = kandidatStatusSvarMottattRecord.copy(
            status = "FERDIGBEHANDLET",
        )
        val personoversiktStatus = PersonOversiktStatus(
            fnr = ARBEIDSTAKER_FNR,
            isAktivKartleggingssporsmalVurdering = true,
        )
        personOversiktStatusRepository.createPersonOversiktStatus(personoversiktStatus)

        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusFerdigbehandletRecord,
            topic = KartleggingssporsmalKandidatStatusConsumer.KARTLEGGINGSSPORSMAL_KANDIDAT_STATUS_TOPIC,
        )

        runBlocking { kartleggingssporsmalKandidatStatusConsumer.pollAndProcessRecords(kafkaConsumer) }

        verify(exactly = 1) { kafkaConsumer.commitSync() }

        val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
            personident = PersonIdent(ARBEIDSTAKER_FNR),
        )
        assertNotNull(personstatus)
        assertEquals(kandidatStatusSvarMottattRecord.personident, personstatus.fnr)
        assertFalse(personstatus.isAktivKartleggingssporsmalVurdering)
    }

    @Test
    fun `Does not commit offset when updating personoversikt status fails`() {
        val failure = RuntimeException("Database update failed")
        val failingService = mockk<PersonoversiktStatusService>()
        every {
            failingService.upsertKartleggingssporsmalKandidatStatus(
                personident = PersonIdent(ARBEIDSTAKER_FNR),
                isAktivKandidat = false,
            )
        } returns Result.failure(failure)
        val consumer = KartleggingssporsmalKandidatStatusConsumer(personoversiktStatusService = failingService)
        kafkaConsumer.mockPollConsumerRecords(
            recordValue = kandidatStatusSvarMottattRecord.copy(status = "FERDIGBEHANDLET"),
            recordValue2 = kandidatStatusSvarMottattRecord.copy(
                kandidatUuid = UUID.randomUUID(),
                status = "FERDIGBEHANDLET",
            ),
            topic = KartleggingssporsmalKandidatStatusConsumer.KARTLEGGINGSSPORSMAL_KANDIDAT_STATUS_TOPIC,
        )

        val thrown = assertFailsWith<RuntimeException> {
            runBlocking { consumer.pollAndProcessRecords(kafkaConsumer) }
        }

        assertEquals(failure, thrown)
        verify(exactly = 1) {
            failingService.upsertKartleggingssporsmalKandidatStatus(
                personident = PersonIdent(ARBEIDSTAKER_FNR),
                isAktivKandidat = false,
            )
        }
        verify(exactly = 0) { kafkaConsumer.commitSync() }
    }
}
