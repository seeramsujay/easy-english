# EasyEnglish — every day-to-day task is one command. Run `make` to list them.
# Needs: a JDK (any version; Gradle fetches 17), the Android SDK, and Node 22 for the servers.

GRADLE := cd android && ./gradlew
ADB    ?= adb
APP_ID := com.easyenglish.easy_english

.DEFAULT_GOAL := help
.PHONY: help run apk release bundle test lint check clean logs uninstall \
        signaling-dev signaling-test signaling-login signaling-deploy coach-test

help: ## List available commands
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  make %-17s %s\n", $$1, $$2}'

# ----- Android app ---------------------------------------------------------------------------

run: ## Build, install and open the debug app on the connected phone/emulator
	$(GRADLE) installDebug
	$(ADB) shell am start -n $(APP_ID).debug/com.easyenglish.app.MainActivity

apk: ## Debug APKs -> android/app/build/outputs/apk/debug/
	$(GRADLE) assembleDebug

release: ## Minified release APKs, one per CPU type + universal (signed if android/key.properties exists)
	$(GRADLE) assembleRelease

bundle: ## Play Store bundle (.aab)
	$(GRADLE) bundleRelease

test: ## Android unit tests
	$(GRADLE) testDebugUnitTest

lint: ## Android lint
	$(GRADLE) lintDebug

logs: ## Follow the app's logs on the connected device
	$(ADB) logcat --pid=$$($(ADB) shell pidof -s $(APP_ID).debug)

uninstall: ## Remove the debug app from the device
	$(ADB) uninstall $(APP_ID).debug

clean: ## Delete Android build outputs
	$(GRADLE) clean

# ----- Servers (optional, both free) ---------------------------------------------------------

signaling-dev: ## Run the call signaling server locally (emulator: Settings → Advanced → http://10.0.2.2:8787)
	cd signaling && npm install --no-audit --no-fund && npm run dev

signaling-test: ## Test the signaling server against a local Workers runtime
	cd signaling && npm install --no-audit --no-fund && npm test

signaling-login: ## Log in to Cloudflare (opens a browser; approve within ~2 minutes)
	cd signaling && npm install --no-audit --no-fund && npx wrangler login

signaling-deploy: ## Deploy the signaling server to your free Cloudflare account (logs in first if needed)
	cd signaling && npm install --no-audit --no-fund && (npx wrangler whoami 2>/dev/null | grep -q "associated with" || npx wrangler login) && npm run deploy

coach-test: ## Test the optional AI coach proxy (api/coach.js)
	node --test api/test/coach.test.mjs

# ----- Everything ----------------------------------------------------------------------------

check: test lint signaling-test coach-test ## Everything CI runs
	$(GRADLE) assembleRelease
