package com.trvl.app.data

import com.trvl.app.debrid.Debrid
import com.trvl.app.debrid.DebridException
import com.trvl.app.reborn.Reborn
import com.trvl.app.usenet.NntpClient
import com.trvl.app.usenet.NntpLoginRefused
import com.trvl.app.usenet.UsenetAccount

/** What a service says about the user's key or login. */
enum class ServiceCheck {
    OK,
    /** The key is right, but the account can't unlock links. */
    NOT_PREMIUM,
    REFUSED,
    /** No clear answer (no connection, the service is down): says nothing about the key. */
    UNKNOWN,
}

/** Asks each service whether it takes the user's key. Each one is sent only to its own service. Blocking. */
internal object ServiceChecks {
    private const val USER_AGENT = "trvl-android/${com.trvl.app.BuildConfig.VERSION_NAME}"

    fun debrid(d: Debrid, key: String): ServiceCheck = of { if (d.client(cleanKey(key), USER_AGENT).account()) ServiceCheck.OK else ServiceCheck.NOT_PREMIUM }
    fun tmdb(key: String): ServiceCheck = of { ofStatus(TmdbLogos.status(cleanKey(key))) }
    fun reborn(reborn: Reborn): ServiceCheck = of { ofStatus(reborn.status()) }
    fun usenet(account: UsenetAccount): ServiceCheck = of { NntpClient(account).use { it.connect() }; ServiceCheck.OK }

    fun ofStatus(status: Int): ServiceCheck = when (status) {
        in 200..299 -> ServiceCheck.OK
        401, 403 -> ServiceCheck.REFUSED
        else -> ServiceCheck.UNKNOWN
    }

    /** Only the kind of failure is kept: messages could repeat what was sent. */
    fun of(ask: () -> ServiceCheck): ServiceCheck = try {
        ask()
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        if (e is NntpLoginRefused || e is DebridException && e.badKey) ServiceCheck.REFUSED else ServiceCheck.UNKNOWN
    }
}
