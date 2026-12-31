package dev.pyrlyn.diffhive

import kotlin.test.*

class GitHubSettingsTest {
    private val complete = mapOf(
        GitHubSettings.TOKEN to "secret-token",
        GitHubSettings.REPOSITORIES to "example/atlas, example/fern,",
    )

    @Test fun nothingConfiguredStaysOffline() {
        assertEquals(GitHubSettings.Off, GitHubSettings.read(emptyMap()))
        assertEquals(GitHubSettings.Off, GitHubSettings.read(mapOf(GitHubSettings.TOKEN to " ", "GITHUB_TOKEN" to "other")))
    }

    @Test fun completeSettingsSelectRepositoriesOnGitHub() {
        val ready = assertIs<GitHubSettings.Ready>(GitHubSettings.read(complete))
        assertEquals(listOf("example/atlas", "example/fern"), ready.repositories.map { it.display })
        assertEquals("https://api.github.com", ready.host.apiRoot)
        assertNull(ready.account)
    }

    @Test fun enterpriseHostHasItsOwnHttpsRoot() {
        val ready = assertIs<GitHubSettings.Ready>(
            GitHubSettings.read(complete + (GitHubSettings.HOST to "Git.Example.com") + (GitHubSettings.ACCOUNT to "octo")),
        )
        assertEquals(GitHubHost("git.example.com", "https://git.example.com/api/v3"), ready.host)
        assertEquals("octo", ready.account)
    }

    @Test fun incompleteOrMalformedSettingsNameTheVariableButNoValue() {
        val broken = mapOf(
            GitHubSettings.TOKEN to complete - GitHubSettings.TOKEN,
            GitHubSettings.REPOSITORIES to complete + (GitHubSettings.REPOSITORIES to "example/atlas,private-value"),
            GitHubSettings.HOST to complete + (GitHubSettings.HOST to "https://private-value/path"),
        )
        for ((variable, environment) in broken) {
            val reason = assertIs<GitHubSettings.Invalid>(GitHubSettings.read(environment)).reason
            assertTrue(variable in reason, reason)
            assertFalse("private-value" in reason, reason)
        }
        val split = assertIs<GitHubSettings.Invalid>(GitHubSettings.read(complete + (GitHubSettings.TOKEN to "private\nvalue")))
        assertFalse("private" in split.reason)
    }

    @Test fun tokenIsNeverPrinted() {
        assertEquals("AccessToken(redacted)", AccessToken("secret-token").toString())
    }

    @Test fun smokeWithoutSettingsSaysWhatIsMissing() {
        val lines = mutableListOf<String>()
        assertEquals(2, runInboxSmoke(GitHubSettings.Off, lines::add))
        assertTrue(GitHubSettings.TOKEN in lines.single())
    }
}
