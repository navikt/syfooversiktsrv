package no.nav.syfo.util.cache

import com.fasterxml.jackson.databind.ObjectMapper
import no.nav.syfo.util.configuredJacksonMapper
import org.slf4j.LoggerFactory
import redis.clients.jedis.RedisClient
import redis.clients.jedis.exceptions.JedisConnectionException
import redis.clients.jedis.params.SetParams
import kotlin.reflect.KClass

class ValkeyStore(
    private val redisClient: RedisClient,
) {
    val objectMapper: ObjectMapper = configuredJacksonMapper()

    inline fun <reified T> getObject(
        key: String,
    ): T? {
        return get(key)?.let { it ->
            objectMapper.readValue(it, T::class.java)
        }
    }

    inline fun <reified T> getListObject(key: String): List<T>? {
        val value = get(key)
        return if (value != null) {
            objectMapper.readValue(value, objectMapper.typeFactory.constructCollectionType(ArrayList::class.java, T::class.java))
        } else {
            null
        }
    }

    fun get(
        key: String,
    ): String? {
        try {
            return redisClient.get(key)
        } catch (e: JedisConnectionException) {
            log.warn("Got connection error when fetching from valkey! Continuing without cached value", e)
            return null
        }
    }

    fun <T : Any> getObjectList(
        classType: KClass<T>,
        keyList: List<String>,
    ): List<T> {
        return if (keyList.isEmpty()) {
            emptyList()
        } else {
            get(keyList = keyList).map {
                classType.java
                objectMapper.readValue(it, classType.java)
            }
        }
    }

    fun get(
        keyList: List<String>,
    ): List<String> {
        return try {
            redisClient.mget(*keyList.toTypedArray()).filterNotNull()
        } catch (e: JedisConnectionException) {
            log.warn("Got connection error when fetching from valkey! Continuing without cached value", e)
            emptyList()
        }
    }

    fun <T> setObject(
        key: String,
        value: T,
        expireSeconds: Long,
    ) {
        val valueJson = objectMapper.writeValueAsString(value)
        set(key, valueJson, expireSeconds)
    }

    fun set(
        key: String,
        value: String,
        expireSeconds: Long,
    ) {
        try {
            redisClient.set(
                key,
                value,
                SetParams().ex(expireSeconds),
            )
        } catch (e: JedisConnectionException) {
            log.warn("Got connection error when storing in valkey! Continue without caching", e)
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(ValkeyStore::class.java)
    }
}
