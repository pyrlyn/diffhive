package ci

import (
	"github.com/pyrlyn/ci/pipeline"
	shared "github.com/pyrlyn/ci/steps"
)

// Order: Linux, then macOS and Windows. A failed job stops the rest.
// A pull request starts this once, when it is opened or marked ready for review; drafts and later
// pushes start nothing. Comment `/ci` or `run ci` on the pull request to run it for the last commit
// (ci-command.yml). GitHub does not count such a run on the pull request, so `manual-result` copies
// its result to the commit.
workflows: ci: {
	name: "Foundation"
	on: {
		pull_request: types: pipeline.#PullRequestTypes
		push: branches:      ["main"]
		workflow_dispatch: null
	}
	permissions: contents: "read"
	// A push gets its own group, so every commit on main is tested. A pull request and the manual runs
	// on its branch share a group, so a new run replaces the old one.
	concurrency: pipeline.#Concurrency & {#push: "sha", "cancel-in-progress": "${{ github.event_name != 'push' }}"}
	jobs: {
		workflows: pipeline.#Generated
		linux: {
			name:      "desktop (ubuntu-latest)"
			if:        pipeline.#NotDraft
			"runs-on": "ubuntu-latest"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupJava.ref
				with: {
					distribution:   "temurin"
					"java-version": "21"
				}
			}, {
				uses: shared.#Actions.setupGradle.ref
				with: {
					"gradle-version": "9.9.4"
					"cache-disabled": true
				}
			}, {
				run: "gradle :desktop:jvmTest :desktop:compileKotlinJvm --no-daemon"
			}, {
				shell: "bash"
				run: """
					command -v xvfb-run
					set -o pipefail
					timeout 160 xvfb-run -a gradle :desktop:run --args=--window-smoke --no-daemon | tee window.log
					grep -Fx DIFFHIVE_FIXTURE_WINDOW_SHOWING window.log

					"""
			}]
		}
		desktop: {
			needs: ["workflows", "linux"]
			strategy: {
				"fail-fast": true
				matrix: os: ["macos-latest", "windows-latest"]
			}
			"runs-on": "${{ matrix.os }}"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupJava.ref
				with: {
					distribution:   "temurin"
					"java-version": "21"
				}
			}, {
				uses: shared.#Actions.setupGradle.ref
				with: {
					"gradle-version": "9.9.4"
					"cache-disabled": true
				}
			}, {
				run: "gradle :desktop:jvmTest :desktop:compileKotlinJvm --no-daemon"
			}]
		}
		"manual-result": pipeline.#ManualResult & {needs: ["workflows", "linux", "desktop"]}
	}
}
