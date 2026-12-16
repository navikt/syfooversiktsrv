package no.nav.syfo.infrastructure.kafka

import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import no.nav.syfo.application.IPersonOversiktStatusRepository
import no.nav.syfo.application.PersonBehandlendeEnhetService
import no.nav.syfo.application.oppfolgingsoppgave.OppfolgingsoppgaveRecord
import no.nav.syfo.application.oppfolgingsoppgave.OppfolgingsoppgaveService
import no.nav.syfo.domain.PersonIdent
import no.nav.syfo.domain.PersonOversiktStatus
import no.nav.syfo.infrastructure.kafka.oppfolgingsoppgave.OppfolgingsoppgaveConsumer
import no.nav.syfo.testutil.*
import no.nav.syfo.testutil.generator.generateKafkaHuskelapp
import no.nav.syfo.testutil.generator.huskelappConsumerRecord
import no.nav.syfo.testutil.generator.huskelappTopicPartition
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertFailsWith

class OppfolgingsoppgaveConsumerTest {
    private val externalMockEnvironment = ExternalMockEnvironment.instance
    private val internalMockEnvironment = InternalMockEnvironment.instance
    private val database = externalMockEnvironment.database
    private val personOversiktStatusRepository = externalMockEnvironment.personOversiktStatusRepository

    private val kafkaConsumerMock = mockk<KafkaConsumer<String, OppfolgingsoppgaveRecord>>()
    private val oppfolgingsoppgaveService = OppfolgingsoppgaveService(
        personBehandlendeEnhetService = internalMockEnvironment.personBehandlendeEnhetService,
        personOversiktStatusRepository = externalMockEnvironment.personOversiktStatusRepository,
    )
    private val oppfolgingsoppgaveConsumer = OppfolgingsoppgaveConsumer(oppfolgingsoppgaveService)

    private val frist = LocalDate.now().plusWeeks(1)

    @BeforeEach
    fun setUp() {
        database.resetDatabase()
        clearMocks(kafkaConsumerMock)
        every { kafkaConsumerMock.commitSync() } returns Unit
    }

    @Test
    fun `Does not commit offset when updating personoversikt status fails`() {
        val failure = RuntimeException("Database update failed")
        val personident = PersonIdent(UserConstants.ARBEIDSTAKER_FNR)
        val repository = mockk<IPersonOversiktStatusRepository>()
        every { repository.getPersonOversiktStatus(personident) } returns PersonOversiktStatus(fnr = personident.value)
        every {
            repository.updateOppfolgingsoppgave(
                personIdent = personident,
                isActive = false,
            )
        } returns Result.failure(failure)
        val service = OppfolgingsoppgaveService(
            personBehandlendeEnhetService = mockk<PersonBehandlendeEnhetService>(),
            personOversiktStatusRepository = repository,
        )
        val consumer = OppfolgingsoppgaveConsumer(service)
        mockIncomingKafkaRecord(
            kafkaRecord = generateKafkaHuskelapp(isActive = false, frist = null),
            kafkaConsumerMock = kafkaConsumerMock,
        )

        val thrown = assertFailsWith<RuntimeException> {
            runBlocking { consumer.pollAndProcessRecords(kafkaConsumerMock) }
        }

        assertEquals(failure, thrown)
        verify(exactly = 0) { kafkaConsumerMock.commitSync() }
    }

    @Nested
    @DisplayName("No PersonOversiktStatus exists for personident")
    inner class NoPersonOversiktStatusExists {

        @Test
        fun `Creates new PersonOversiktStatus for personident from kafka record with active huskelapp and frist`() {
            val activeHuskelappWithFrist = generateKafkaHuskelapp(isActive = true, frist = frist)
            mockIncomingKafkaRecord(
                kafkaRecord = activeHuskelappWithFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking { oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock) }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }

            val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(UserConstants.ARBEIDSTAKER_FNR)
            )
            assertNotNull(personstatus)
            assertEquals(activeHuskelappWithFrist.personIdent, personstatus!!.fnr)
            assertTrue(personstatus.isAktivOppfolgingsoppgave)
        }

        @Test
        fun `Creates new PersonOversiktStatus for personident from kafka record with active huskelapp no frist`() {
            val activeHuskelappNoFrist = generateKafkaHuskelapp(isActive = true, frist = null)
            mockIncomingKafkaRecord(
                kafkaRecord = activeHuskelappNoFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }

            val personstatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(UserConstants.ARBEIDSTAKER_FNR)
            )
            assertNotNull(personstatus)
            assertEquals(activeHuskelappNoFrist.personIdent, personstatus!!.fnr)
            assertTrue(personstatus.isAktivOppfolgingsoppgave)
        }

        @Test
        fun `Updates PersonOversiktStatus tildeltEnhet for personident from kafka record with active huskelapp`() {
            val activeHuskelappNoFrist = generateKafkaHuskelapp(isActive = true, frist = null)
            mockIncomingKafkaRecord(
                kafkaRecord = activeHuskelappNoFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }

            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(UserConstants.ARBEIDSTAKER_FNR)
            )
            assertNotNull(pPersonOversiktStatus)
            assertNotNull(pPersonOversiktStatus!!.enhet)
        }

        @Test
        fun `Does not update PersonOversiktStatus tildeltEnhet for personident from kafka record with inactive huskelapp`() {
            val inactiveHuskelappNoFrist = generateKafkaHuskelapp(isActive = false, frist = null)
            mockIncomingKafkaRecord(
                kafkaRecord = inactiveHuskelappNoFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }

            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(UserConstants.ARBEIDSTAKER_FNR)
            )
            assertNotNull(pPersonOversiktStatus)
            assertNull(pPersonOversiktStatus!!.enhet)
        }

        @Test
        fun `Does not update PersonOversiktStatus tildeltEnhet for personident from kafka record with active huskelapp and failing call to behandlende enhet`() {
            val personIdent = UserConstants.ARBEIDSTAKER_ENHET_ERROR_PERSONIDENT.value
            val activeHuskelappNoFrist = generateKafkaHuskelapp(isActive = true, frist = null, personIdent = personIdent)
            mockIncomingKafkaRecord(
                kafkaRecord = activeHuskelappNoFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }

            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(personIdent)
            )
            assertNotNull(pPersonOversiktStatus)
            assertNull(pPersonOversiktStatus!!.enhet)
        }
    }

    @Nested
    @DisplayName("Existing PersonOversikStatus for personident")
    inner class ExistingPersonOversikStatus {

        @Test
        fun `Updates trenger_oppfolging from kafka record with active huskelapp and frist`() {
            val activeHuskelappWithFrist = generateKafkaHuskelapp(isActive = true, frist = frist)
            val personident = UserConstants.ARBEIDSTAKER_FNR
            database.createPersonOversiktStatus(
                personOversiktStatus = PersonOversiktStatus(fnr = personident)
            )
            mockIncomingKafkaRecord(
                kafkaRecord = activeHuskelappWithFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }
            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(personident)
            )
            assertNotNull(pPersonOversiktStatus)
            assertEquals(activeHuskelappWithFrist.personIdent, pPersonOversiktStatus!!.fnr)
            assertTrue(pPersonOversiktStatus.isAktivOppfolgingsoppgave)
        }

        @Test
        fun `Updates to trenger_oppfolging false from kafka record with inactive huskelapp and frist`() {
            val inactiveHuskelappWithFrist = generateKafkaHuskelapp(isActive = false, frist = frist)
            val personident = UserConstants.ARBEIDSTAKER_FNR
            database.createPersonOversiktStatus(
                personOversiktStatus = PersonOversiktStatus(
                    fnr = personident,
                ).copy(
                    isAktivOppfolgingsoppgave = true,
                )
            )
            mockIncomingKafkaRecord(
                kafkaRecord = inactiveHuskelappWithFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }
            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(personident)
            )
            assertNotNull(pPersonOversiktStatus)
            assertEquals(inactiveHuskelappWithFrist.personIdent, pPersonOversiktStatus!!.fnr)
            assertFalse(pPersonOversiktStatus.isAktivOppfolgingsoppgave)
        }

        @Test
        fun `Updates to trenger_oppfolging false from kafka record with inactive huskelapp and no frist`() {
            val inactiveHuskelappNoFrist = generateKafkaHuskelapp(isActive = false, frist = null)
            val personident = UserConstants.ARBEIDSTAKER_FNR
            database.createPersonOversiktStatus(
                personOversiktStatus = PersonOversiktStatus(
                    fnr = personident,
                ).copy(
                    isAktivOppfolgingsoppgave = true,
                )
            )
            mockIncomingKafkaRecord(
                kafkaRecord = inactiveHuskelappNoFrist,
                kafkaConsumerMock = kafkaConsumerMock,
            )

            runBlocking {
                oppfolgingsoppgaveConsumer.pollAndProcessRecords(consumer = kafkaConsumerMock)
            }

            verify(exactly = 1) {
                kafkaConsumerMock.commitSync()
            }
            val pPersonOversiktStatus = personOversiktStatusRepository.getPersonOversiktStatus(
                PersonIdent(personident)
            )
            assertNotNull(pPersonOversiktStatus)
            assertEquals(inactiveHuskelappNoFrist.personIdent, pPersonOversiktStatus!!.fnr)
            assertFalse(pPersonOversiktStatus.isAktivOppfolgingsoppgave)
        }
    }
}

fun mockIncomingKafkaRecord(kafkaRecord: OppfolgingsoppgaveRecord, kafkaConsumerMock: KafkaConsumer<String, OppfolgingsoppgaveRecord>) {
    every { kafkaConsumerMock.poll(any<Duration>()) } returns ConsumerRecords(
        mapOf(
            huskelappTopicPartition() to listOf(
                huskelappConsumerRecord(
                    oppfolgingsoppgaveRecord = kafkaRecord,
                ),
            )
        )
    )
}
