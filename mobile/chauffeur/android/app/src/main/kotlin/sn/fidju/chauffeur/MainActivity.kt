package sn.fidju.chauffeur

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

// Écran gardé allumé pendant le service, à la demande de l'app (FLAG_KEEP_SCREEN_ON,
// canal sn.fidju.chauffeur/keep_screen_on, L1-TRK-01).
//
// Réglages de sécurité de l'écran de connexion (ADR 0055, décision 3) :
// - FLAG_SECURE posé ou retiré par l'app (canal sn.fidju.chauffeur/secure_screen) ;
// - activité exclue de la saisie automatique, vue web comprise (règle 4 f).
// Aucune interface JavaScript n'est exposée à la page (règle 4 a).
class MainActivity : FlutterActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        // Clé EC de la tablette dans le Keystore (canal sn.fidju.chauffeur/tablet_key, ADR 0040).
        TabletKeyChannel.register(this, flutterEngine.dartExecutor.binaryMessenger)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "sn.fidju.chauffeur/secure_screen")
            .setMethodCallHandler { call, result ->
                if (call.method == "setSecure") {
                    if (call.arguments == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    result.success(null)
                } else {
                    result.notImplemented()
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "sn.fidju.chauffeur/keep_screen_on")
            .setMethodCallHandler { call, result ->
                if (call.method == "setKeepScreenOn") {
                    if (call.arguments == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    result.success(null)
                } else {
                    result.notImplemented()
                }
            }
    }
}
