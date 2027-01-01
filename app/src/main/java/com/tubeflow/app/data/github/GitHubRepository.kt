package com.tubeflow.app.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

data class GitHubProfile(
    val login: String,
    val name: String?,
    val avatarUrl: String?,
    val bio: String?,
    val blog: String?,
    val htmlUrl: String?,
    val twitterUsername: String?,
    val publicRepos: Int,
    val followers: Int
)

@Serializable
private data class GitHubUserDto(
    val login: String = "",
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val bio: String? = null,
    val blog: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("twitter_username") val twitterUsername: String? = null,
    @SerialName("public_repos") val publicRepos: Int = 0,
    val followers: Int = 0
)

/**
 * Fetches public GitHub profile data directly from the GitHub REST API. Only the public
 * profile endpoint is used; no tokens or credentials are sent or stored.
 */
class GitHubRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetchUser(username: String): Result<GitHubProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = "https://api.github.com/users/${username.trim().trim('/')}"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "TubeFlow-Android")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub returned HTTP $code")
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val dto = json.decodeFromString(GitHubUserDto.serializer(), body)
                val login = dto.login.trim()
                if (login.isBlank()) throw IllegalStateException("GitHub profile response was incomplete.")
                GitHubProfile(
                    login = login,
                    name = dto.name?.trim()?.takeIf { it.isNotBlank() },
                    avatarUrl = dto.avatarUrl?.trim()?.takeIf { it.isNotBlank() },
                    bio = dto.bio?.trim()?.takeIf { it.isNotBlank() },
                    blog = dto.blog?.trim()?.takeIf { it.isNotBlank() },
                    htmlUrl = dto.htmlUrl?.trim()?.takeIf { it.isNotBlank() },
                    twitterUsername = dto.twitterUsername?.trim()?.takeIf { it.isNotBlank() },
                    publicRepos = dto.publicRepos.coerceAtLeast(0),
                    followers = dto.followers.coerceAtLeast(0)
                )
            } finally {
                connection.disconnect()
            }
        }
    }
}
