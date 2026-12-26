package com.todobom.opennotescanner

import com.todobom.opennotescanner.updates.Ed25519Verifier
import com.todobom.opennotescanner.updates.HaokeUpdateCheckStatus
import com.todobom.opennotescanner.updates.HaokeUpdateController
import com.todobom.opennotescanner.updates.HaokeUpdateIdentity
import com.todobom.opennotescanner.updates.HaokeUpdateManifestVerifier
import com.todobom.opennotescanner.updates.HaokeUpdateService
import com.todobom.opennotescanner.updates.HaokeUpdateStore
import com.todobom.opennotescanner.updates.HaokeUpdateValidationException
import com.todobom.opennotescanner.updates.StrictBase64
import com.todobom.opennotescanner.updates.StrictJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class HaokeUpdateClientTest {

    private val softwareId = HaokeUpdateController.SOFTWARE_ID
    private val appId = HaokeUpdateController.STABLE_APPLICATION_ID
    private val certSha = HaokeUpdateController.STABLE_CERTIFICATE_SHA256
    private val keyId = HaokeUpdateController.PINNED_KEY_ID
    private val baseNowMs = 1_798_000_000_000L // 2026-12-23T...

    private class MemoryStore(var allowWrite: Boolean = true) : HaokeUpdateStore {
        val data = LinkedHashMap<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String): Boolean {
            if (!allowWrite) return false
            data[key] = value
            return true
        }
    }

    private fun generateEd25519KeyPair(): Pair<ByteArray, PrivateKey> {
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        val kp = kpg.generateKeyPair()
        val x509 = kp.public.encoded
        // X.509 SubjectPublicKeyInfo for Ed25519 ends with the raw 32-byte public key
        val rawPub = x509.copyOfRange(x509.size - 32, x509.size)
        return rawPub to kp.private
    }

    private fun signEnvelope(
        privateKey: PrivateKey,
        payloadMap: Map<String, Any?>,
        envelopeKeyId: String = keyId
    ): ByteArray {
        val payloadBytes = StrictJson.encode(payloadMap).toByteArray(StandardCharsets.UTF_8)
        val sig = Signature.getInstance("Ed25519").apply {
            initSign(privateKey)
            update(payloadBytes)
        }.sign()
        val envelope = linkedMapOf<String, Any?>(
            "algorithm" to "Ed25519",
            "keyId" to envelopeKeyId,
            "payload" to StrictBase64.encode(payloadBytes),
            "signature" to StrictBase64.encode(sig)
        )
        return StrictJson.encode(envelope).toByteArray(StandardCharsets.UTF_8)
    }

    private fun sampleIdentity(versionCode: Long = 39L, sdk: Int = 31): HaokeUpdateIdentity =
        HaokeUpdateIdentity(
            applicationId = appId,
            channel = "stable",
            versionCode = versionCode,
            certificateSha256 = certSha,
            sdk = sdk,
            abis = listOf("arm64-v8a", "armeabi-v7a")
        )

    private fun publishedPayload(
        revision: Long = 1L,
        versionCode: Long = 40L,
        versionName: String = "1.0.36-haoke.4",
        swId: String = softwareId,
        targetAppId: String = appId,
        channel: String = "stable",
        cert: String = certSha,
        minSdk: Int = 21,
        abis: List<String> = listOf("arm64-v8a"),
        issuedAt: String = "2026-12-23T00:00:00.000Z",
        expiresAt: String = "2026-12-24T12:00:00.000Z",
        publishedAt: String = "2026-12-23T00:00:00.000Z",
        pageUrl: String = "https://haoke.org/software/$swId/releases/rel-$revision"
    ): Map<String, Any?> = linkedMapOf(
        "schemaVersion" to 1,
        "applicationId" to targetAppId,
        "channel" to channel,
        "revision" to revision,
        "issuedAt" to issuedAt,
        "expiresAt" to expiresAt,
        "status" to "published",
        "release" to linkedMapOf(
            "releaseId" to "rel-$revision",
            "softwareId" to swId,
            "versionCode" to versionCode,
            "versionName" to versionName,
            "publishedAt" to publishedAt,
            "notes" to linkedMapOf("zh" to "中文更新说明", "en" to "English release notes"),
            "pageUrl" to pageUrl,
            "apkSha256" to "b".repeat(64),
            "certificateSha256" to cert,
            "sizeBytes" to 72000000L,
            "minSdk" to minSdk,
            "abis" to abis
        )
    )

    private fun nonePayload(revision: Long = 0L): Map<String, Any?> = linkedMapOf(
        "schemaVersion" to 1,
        "applicationId" to appId,
        "channel" to "stable",
        "revision" to revision,
        "issuedAt" to "2026-12-23T00:00:00.000Z",
        "expiresAt" to "2026-12-24T12:00:00.000Z",
        "status" to "none",
        "release" to null
    )

    @Test
    fun ed25519VerifierMatchesJdkAndRejectsTamper() {
        val (pub, priv) = generateEd25519KeyPair()
        val msg = "open-note-scanner-signed-feed".toByteArray(StandardCharsets.UTF_8)
        val sig = Signature.getInstance("Ed25519").apply {
            initSign(priv)
            update(msg)
        }.sign()

        assertTrue(Ed25519Verifier.verify(pub, msg, sig))
        val tampered = msg.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(Ed25519Verifier.verify(pub, tampered, sig))
    }

    @Test
    fun verifierAcceptsSignedNoneAndPublishedAndRejectsMismatchedIdentities() {
        val (pub, priv) = generateEd25519KeyPair()
        val verifier = HaokeUpdateManifestVerifier(
            trustedKeys = mapOf(keyId to pub),
            allowedIdentities = setOf(appId to "stable"),
            expectedSoftwareId = softwareId
        )
        val id = sampleIdentity()

        val noneEnv = signEnvelope(priv, nonePayload())
        val noneManifest = verifier.verify(noneEnv, id, baseNowMs)
        assertEquals("none", noneManifest.status)
        assertNull(noneManifest.release)

        val pubEnv = signEnvelope(priv, publishedPayload())
        val pubManifest = verifier.verify(pubEnv, id, baseNowMs)
        assertEquals("published", pubManifest.status)
        assertEquals(40L, pubManifest.release?.versionCode)

        // Wrong softwareId must fail closed
        assertRejects {
            verifier.verify(signEnvelope(priv, publishedPayload(swId = "other-product")), id, baseNowMs)
        }
        // Wrong applicationId must fail closed
        assertRejects {
            verifier.verify(signEnvelope(priv, publishedPayload(targetAppId = "com.other.app")), id, baseNowMs)
        }
        // Wrong channel must fail closed
        assertRejects {
            verifier.verify(signEnvelope(priv, publishedPayload(channel = "qa")), id, baseNowMs)
        }
        // Wrong release signing certificate must fail closed
        assertRejects {
            verifier.verify(signEnvelope(priv, publishedPayload(cert = "c".repeat(64))), id, baseNowMs)
        }
        // Untrusted release URL host must fail closed
        assertRejects {
            verifier.verify(
                signEnvelope(priv, publishedPayload(pageUrl = "https://evil.example/software/$softwareId/releases/rel-1")),
                id,
                baseNowMs
            )
        }
        // Expired manifest must fail closed
        assertRejects {
            verifier.verify(
                signEnvelope(priv, publishedPayload(expiresAt = "2026-12-23T01:00:00.000Z")),
                id,
                baseNowMs + 86_400_000L
            )
        }
        // Validity > 48h must fail closed
        assertRejects {
            verifier.verify(
                signEnvelope(priv, publishedPayload(expiresAt = "2026-12-26T00:00:00.000Z")),
                id,
                baseNowMs
            )
        }
    }

    @Test
    fun serviceEnforcesRollbackDebounceSnoozeIgnoreAndPresentBoundary() {
        val (pub, priv) = generateEd25519KeyPair()
        val verifier = HaokeUpdateManifestVerifier(
            trustedKeys = mapOf(keyId to pub),
            allowedIdentities = setOf(appId to "stable"),
            expectedSoftwareId = softwareId
        )
        val store = MemoryStore()
        val clock = AtomicLong(baseNowMs)
        val fetchCount = AtomicInteger(0)
        var currentEnvelope = signEnvelope(priv, publishedPayload(revision = 2L, versionCode = 40L))

        val service = HaokeUpdateService(
            identity = sampleIdentity(versionCode = 39L),
            verifier = verifier,
            store = store,
            fetch = {
                fetchCount.incrementAndGet()
                currentEnvelope
            },
            clockMs = { clock.get() }
        )

        // 1. Initial automatic check finds v40
        val r1 = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, r1.status)
        assertNotNull(r1.release)
        assertEquals(1, fetchCount.get())

        // 2. Within 60s, automatic check is debounced (no network hit)
        clock.addAndGet(15_000L)
        val r2 = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, r2.status)
        assertEquals(1, fetchCount.get())

        // 3. Present boundary refuses when route unsafe & does not consume reminder
        var shownCount = 0
        assertFalse(service.present(r1, automatic = true, canPresent = { false }, show = { shownCount++ }))
        assertEquals(0, shownCount)

        // 4. Present boundary succeeds when route safe & marks promptedVersion
        assertTrue(service.present(r1, automatic = true, canPresent = { true }, show = { shownCount++ }))
        assertEquals(1, shownCount)

        // 5. After debounce window, same version is suppressed automatically, but manual bypasses suppression
        clock.addAndGet(65_000L)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, service.check(manual = false).status)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, service.check(manual = true).status)

        // 6. Snooze suppresses for 24h, then re-arms automatically
        assertTrue(service.snooze(r1.release!!))
        clock.addAndGet(12L * 3600_000L)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, service.check(manual = false).status)
        clock.addAndGet(13L * 3600_000L)
        // Renew issuedAt/expiresAt for same revision=2 (legitimate hourly server renewal)
        currentEnvelope = signEnvelope(
            priv,
            publishedPayload(
                revision = 2L,
                versionCode = 40L,
                issuedAt = "2026-12-24T00:00:00.000Z",
                expiresAt = "2026-12-25T12:00:00.000Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, service.check(manual = false).status)

        // 7. Ignore suppresses same version indefinitely automatically; manual still sees it
        assertTrue(service.ignore(r1.release!!))
        clock.addAndGet(70_000L)
        assertEquals(HaokeUpdateCheckStatus.SKIPPED, service.check(manual = false).status)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, service.check(manual = true).status)

        // 8. Revision rollback rejected
        currentEnvelope = signEnvelope(
            priv,
            publishedPayload(
                revision = 1L,
                versionCode = 40L,
                issuedAt = "2026-12-24T00:00:00.000Z",
                expiresAt = "2026-12-25T12:00:00.000Z"
            )
        )
        assertEquals(HaokeUpdateCheckStatus.INVALID, service.check(manual = true).status)

        // 9. Newer version (revision 3, versionCode 41) remains eligible automatically
        currentEnvelope = signEnvelope(
            priv,
            publishedPayload(
                revision = 3L,
                versionCode = 41L,
                versionName = "1.0.36-haoke.5",
                issuedAt = "2026-12-24T00:00:00.000Z",
                expiresAt = "2026-12-25T12:00:00.000Z"
            )
        )
        clock.addAndGet(70_000L)
        val rNew = service.check(manual = false)
        assertEquals(HaokeUpdateCheckStatus.AVAILABLE, rNew.status)
        assertEquals(41L, rNew.release?.versionCode)

        // 10. Persistence failure fails closed on present()
        store.allowWrite = false
        assertFalse(service.present(rNew, automatic = true, canPresent = { true }, show = { shownCount++ }))
        assertEquals(1, shownCount)
    }

    private fun assertRejects(block: () -> Unit) {
        try {
            block()
            fail("Expected HaokeUpdateValidationException")
        } catch (_: HaokeUpdateValidationException) {
            // expected
        }
    }
}
