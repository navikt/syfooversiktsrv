package no.nav.syfo.testutil

import no.nav.syfo.ApplicationState
import no.nav.syfo.util.cache.ValkeyStore
import no.nav.syfo.application.OppfolgingstilfelleService
import no.nav.syfo.application.PersonBehandlendeEnhetService
import no.nav.syfo.application.PersonoversiktStatusService
import no.nav.syfo.infrastructure.clients.azuread.AzureAdClient
import no.nav.syfo.infrastructure.clients.behandlendeenhet.BehandlendeEnhetClient
import no.nav.syfo.infrastructure.clients.pdl.PdlClient
import no.nav.syfo.infrastructure.clients.veileder.VeilederClient
import no.nav.syfo.infrastructure.database.repository.PersonOversiktStatusRepository
import no.nav.syfo.infrastructure.database.TransactionManager
import no.nav.syfo.testutil.mock.*
import redis.clients.jedis.ConnectionPoolConfig
import redis.clients.jedis.DefaultJedisClientConfig
import redis.clients.jedis.HostAndPort
import redis.clients.jedis.RedisClient
import redis.clients.jedis.SslOptions

class ExternalMockEnvironment private constructor() {
    val applicationState: ApplicationState = testAppState()
    val database = TestDatabase()
    val environment = testEnvironment()
    val redisConfig = environment.valkeyConfig
    var valkeyStore = ValkeyStore(
        RedisClient.builder()
            .poolConfig(ConnectionPoolConfig())
            .hostAndPort(HostAndPort(redisConfig.host, redisConfig.port))
            .clientConfig(
                DefaultJedisClientConfig.builder()
                    .password(redisConfig.valkeyPassword)
                    .apply {
                        if (redisConfig.ssl) {
                            sslOptions(SslOptions.defaults())
                        }
                    }
                    .build()
            )
            .build()
    )

    val mockHttpClient = mockHttpClient(environment = environment)
    val wellKnownVeilederV2 = wellKnownVeilederV2Mock()

    val personOversiktStatusRepository = PersonOversiktStatusRepository(database = database)

    private val azureAdClient = AzureAdClient(
        azureEnvironment = environment.azure,
        valkeyStore = valkeyStore,
        httpClient = mockHttpClient,
    )
    private val pdlClient = PdlClient(
        azureAdClient = azureAdClient,
        clientEnvironment = environment.clients.pdl,
        httpClient = mockHttpClient
    )
    private val veilederClient = VeilederClient(
        azureAdClient = azureAdClient,
        clientEnvironment = environment.clients.syfoveileder,
        valkeyStore = valkeyStore,
        httpClient = mockHttpClient
    )

    val personoversiktStatusService = PersonoversiktStatusService(
        pdlClient = pdlClient,
        personoversiktStatusRepository = personOversiktStatusRepository,
        transactionManager = TransactionManager(database),
    )
    val personBehandlendeEnhetService = PersonBehandlendeEnhetService(
        personoversiktStatusRepository = personOversiktStatusRepository,
        behandlendeEnhetClient = BehandlendeEnhetClient(
            azureAdClient = azureAdClient,
            clientEnvironment = environment.clients.syfobehandlendeenhet,
            httpClient = mockHttpClient
        )
    )
    val oppfolgingstilfelleService = OppfolgingstilfelleService(
        pdlClient = pdlClient,
        personOversiktStatusRepository = personOversiktStatusRepository,
        veilederClient = veilederClient
    )

    companion object {
        val instance: ExternalMockEnvironment = ExternalMockEnvironment()
    }
}
