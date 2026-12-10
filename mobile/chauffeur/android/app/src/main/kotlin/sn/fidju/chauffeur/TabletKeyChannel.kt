package sn.fidju.chauffeur

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.Executors

// Clé EC P-256 de la tablette dans l'Android Keystore (ADR 0040, points 2 et 12).
// La clé privée n'en sort jamais : seules la signature (DER) et la clé publique
// (X.509 SubjectPublicKeyInfo, DER) traversent le canal. Toute la logique de
// l'assertion JWT est en Dart. Rien du contenu signé n'est journalisé.
object TabletKeyChannel {
    private const val CHANNEL = "sn.fidju.chauffeur/tablet_key"
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "fidju_tablet_client_key"

    // Un seul fil : la génération (StrongBox) et la signature peuvent durer.
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var strongBoxPresent = false

    fun register(context: Context, messenger: BinaryMessenger) {
        strongBoxPresent = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        MethodChannel(messenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "sign" -> {
                    val data = call.arguments as? ByteArray
                    if (data == null) {
                        result.error("bad_arguments", "octets attendus", null)
                    } else {
                        respond(result) { sign(data) }
                    }
                }
                "publicKey" -> respond(result) { publicKey() }
                else -> result.notImplemented()
            }
        }
    }

    private fun respond(result: MethodChannel.Result, work: () -> ByteArray) {
        executor.execute {
            try {
                val value = work()
                main.post { result.success(value) }
            } catch (e: Exception) {
                // Le type seul est renvoyé : jamais de message, qui pourrait citer des données.
                val type = e.javaClass.simpleName
                main.post { result.error("key_error", type, null) }
            }
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    // Génère la paire à la première demande ; la réutilise ensuite.
    private fun ensureKey(store: KeyStore) {
        if (store.containsAlias(ALIAS)) return
        if (strongBoxPresent) {
            try {
                generate(strongBox = true)
                return
            } catch (e: ProviderException) {
                // StrongBoxUnavailableException en est une sous-classe ; certains appareils lèvent
                // une ProviderException générique. On retire un alias créé à moitié, puis repli TEE.
                if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS)
            }
        }
        generate(strongBox = false) // environnement d'exécution de confiance (TEE)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
        generator.initialize(spec)
        generator.generateKeyPair()
    }

    private fun sign(data: ByteArray): ByteArray {
        val store = keyStore()
        ensureKey(store)
        val key = store.getKey(ALIAS, null) as PrivateKey
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(key)
        signature.update(data)
        return signature.sign()
    }

    private fun publicKey(): ByteArray {
        val store = keyStore()
        ensureKey(store)
        return store.getCertificate(ALIAS).publicKey.encoded
    }
}
