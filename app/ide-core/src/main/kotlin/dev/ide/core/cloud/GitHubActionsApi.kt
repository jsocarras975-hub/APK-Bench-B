package dev.ide.core.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The few GitHub REST calls a cloud build makes: the signed-in user, its build repository, the workflow run a
 * push started, that run's jobs, artifacts and logs. Plain [HttpURLConnection] so it works the same on the
 * phone and the desktop with no extra library.
 *
 * Downloads (artifacts, logs) answer with a redirect to short-lived storage; the redirect is followed by hand
 * so the GitHub token is never sent to that other host.
 */
class GitHubActionsApi(private val apiBase: String = "https://api.github.com") {

    class ApiException(val code: Int, message: String) : IOException(message)

    data class Run(val id: Long, val status: String, val conclusion: String?, val htmlUrl: String)
    data class Step(val name: String, val status: String, val conclusion: String?)
    data class Job(val id: Long, val name: String, val status: String, val conclusion: String?, val steps: List<Step>)
    data class Artifact(val id: Long, val name: String, val sizeBytes: Long, val expired: Boolean)

    fun login(token: String): String =
        (get("/user", token) as JsonObject).str("login") ?: throw ApiException(0, "GitHub didn't say who is signed in.")

    /** The repository, or null when it doesn't exist (or the token can't see it). */
    fun repositoryExists(token: String, owner: String, name: String): Boolean = try {
        get("/repos/${enc(owner)}/${enc(name)}", token); true
    } catch (e: ApiException) {
        if (e.code == 404) false else throw e
    }

    fun createPrivateRepository(token: String, name: String, description: String) {
        post("/user/repos", token, buildJsonObject {
            put("name", name)
            put("description", description)
            put("private", true)
            put("auto_init", false)
            put("has_issues", false)
            put("has_wiki", false)
        })
    }

    /** The newest run the push of [sha] started on [branch], or null when GitHub hasn't queued it yet. */
    fun runFor(token: String, owner: String, name: String, branch: String, sha: String): Run? {
        val obj = get("/repos/${enc(owner)}/${enc(name)}/actions/runs?branch=${enc(branch)}&head_sha=${enc(sha)}&per_page=5", token) as JsonObject
        return (obj["workflow_runs"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toRun() }?.maxByOrNull { it.id }
    }

    fun run(token: String, owner: String, name: String, runId: Long): Run =
        (get("/repos/${enc(owner)}/${enc(name)}/actions/runs/$runId", token) as JsonObject).toRun()
            ?: throw ApiException(0, "GitHub's answer about the build couldn't be read.")

    fun jobs(token: String, owner: String, name: String, runId: Long): List<Job> {
        val obj = get("/repos/${enc(owner)}/${enc(name)}/actions/runs/$runId/jobs", token) as JsonObject
        return (obj["jobs"] as? JsonArray).orEmpty().mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            Job(
                id = j.long("id") ?: return@mapNotNull null,
                name = j.str("name").orEmpty(),
                status = j.str("status").orEmpty(),
                conclusion = j.str("conclusion"),
                steps = (j["steps"] as? JsonArray).orEmpty().mapNotNull { s ->
                    (s as? JsonObject)?.let { Step(it.str("name").orEmpty(), it.str("status").orEmpty(), it.str("conclusion")) }
                },
            )
        }
    }

    fun artifacts(token: String, owner: String, name: String, runId: Long): List<Artifact> {
        val obj = get("/repos/${enc(owner)}/${enc(name)}/actions/runs/$runId/artifacts", token) as JsonObject
        return (obj["artifacts"] as? JsonArray).orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            Artifact(a.long("id") ?: return@mapNotNull null, a.str("name").orEmpty(), a.long("size_in_bytes") ?: 0,
                (a["expired"] as? JsonPrimitive)?.content == "true")
        }
    }

    /** Download artifact [artifactId] (a zip) to [target]. */
    fun downloadArtifact(token: String, owner: String, name: String, artifactId: Long, target: Path) {
        download("/repos/${enc(owner)}/${enc(name)}/actions/artifacts/$artifactId/zip", token).use { input ->
            Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The plain-text log of job [jobId]. */
    fun jobLog(token: String, owner: String, name: String, jobId: Long): String =
        download("/repos/${enc(owner)}/${enc(name)}/actions/jobs/$jobId/logs", token).use { it.readBytes().decodeToString() }

    // ---- wire ----------------------------------------------------------------------------------

    private fun get(path: String, token: String): JsonElement = request("GET", path, token, null)

    private fun post(path: String, token: String, body: JsonObject): JsonElement = request("POST", path, token, body.toString())

    private fun request(method: String, path: String, token: String, body: String?): JsonElement {
        val conn = open(apiBase + path, token, method)
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) throw ApiException(code, explain(code, text))
        return if (text.isBlank()) JsonObject(emptyMap()) else JSON.parseToJsonElement(text)
    }

    private fun download(path: String, token: String): InputStream {
        val first = open(apiBase + path, token, "GET").apply { instanceFollowRedirects = false }
        val code = first.responseCode
        if (code in 300..399) {
            val location = first.getHeaderField("Location") ?: throw ApiException(code, "GitHub sent no download link.")
            first.disconnect()
            val second = (URL(location).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 120_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (second.responseCode !in 200..299) throw ApiException(second.responseCode, "The download failed (HTTP ${second.responseCode}).")
            return second.inputStream
        }
        if (code !in 200..299) {
            val text = first.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
            throw ApiException(code, explain(code, text))
        }
        return first.inputStream
    }

    private fun open(url: String, token: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun explain(code: Int, text: String): String {
        val message = runCatching { (JSON.parseToJsonElement(text) as? JsonObject)?.str("message") }.getOrNull()
        return when (code) {
            401 -> "GitHub refused the sign-in. Sign in to GitHub again in Settings → Version control."
            403 -> "GitHub said no${message?.let { ": $it" } ?: ""}. The sign-in may be missing the 'workflow' permission — sign in again."
            404 -> message ?: "Not found on GitHub."
            else -> "GitHub answered HTTP $code${message?.let { ": $it" } ?: ""}."
        }
    }

    private fun JsonObject.toRun(): Run? {
        val id = long("id") ?: return null
        return Run(id, str("status").orEmpty(), str("conclusion"), str("html_url").orEmpty())
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val USER_AGENT = "APK-Bench-B"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
