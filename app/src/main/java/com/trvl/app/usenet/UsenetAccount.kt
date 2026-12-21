package com.trvl.app.usenet

import java.util.UUID

enum class ServerRole(val id: String) {
    PARALLEL("parallel"), BACKUP("backup")
}

private val hostLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

data class UsenetAccount(
    val host: String,
    val user: String,
    val password: String,
    val name: String = host,
    val id: String = UUID.randomUUID().toString(),
    val port: Int = 563,
    val connections: Int = DEFAULT_CONNECTIONS,
    val role: ServerRole = ServerRole.PARALLEL,
    val enabled: Boolean = true,
) {
    companion object {
        const val DEFAULT_CONNECTIONS = 40
        const val MAX_CONNECTIONS = 50
    }

    val isComplete: Boolean get() =
        host.length in 1..253 && host.split('.').all(hostLabel::matches) &&
            port in 1..65535 && connections in 1..MAX_CONNECTIONS &&
            name.isNotBlank() && name.length <= 100 && name.none { it.isISOControl() } &&
            user.isNotBlank() && password.isNotEmpty() && listOf(user, password).all { credential ->
                credential.toByteArray().size <= 480 && credential.none { it.isISOControl() }
            }

    override fun toString() = "UsenetAccount(redacted)"
}

internal fun serverTiers(accounts: List<UsenetAccount>): List<List<UsenetAccount>> {
    val (primary, backups) = accounts.filter { it.enabled && it.isComplete }.partition { it.role == ServerRole.PARALLEL }
    return buildList {
        if (primary.isNotEmpty()) add(primary)
        for (backup in backups) add(listOf(backup))
    }
}

/** One shared format for encrypted storage and the phone page. Only storage includes passwords. */
fun UsenetAccount.toJson(includePassword: Boolean = false) = org.json.JSONObject()
    .put("id", id).put("name", name).put("host", host).put("port", port)
    .put("user", user).put("connections", connections).put("role", role.id).put("enabled", enabled)
    .also { if (includePassword) it.put("password", password) }

fun parseAccounts(json: org.json.JSONArray, saved: List<UsenetAccount> = emptyList()): List<UsenetAccount> {
    require(json.length() <= UsenetAccount.MAX_CONNECTIONS)
    val ids = HashSet<String>()
    return List(json.length()) { i ->
        val item = json.getJSONObject(i)
        fun text(key: String) = requireNotNull(item.opt(key) as? String)
        val id = if (item.has("id")) text("id") else UUID.randomUUID().toString()
        require(UUID.fromString(id).toString() == id && ids.add(id))
        val host = text("host")
        val port = requireNotNull(item.opt("port") as? Int)
        val user = text("user")
        val password = if (item.has("password")) text("password") else saved.singleOrNull {
            it.id == id && it.host == host && it.port == port && it.user == user
        }?.password.orEmpty()
        UsenetAccount(
            id = id, name = text("name"), host = host, port = port, user = user, password = password,
            connections = requireNotNull(item.opt("connections") as? Int),
            role = ServerRole.entries.first { it.id == text("role") },
            enabled = requireNotNull(item.opt("enabled") as? Boolean),
        ).also { require(it.isComplete) }
    }
}
