package sn.fidju.chauffeur

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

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
    }
}
