import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../alert_controller.dart';
import '../alert_models.dart';
import '../alert_screen.dart' show alertFailureText;
import '../alert_state.dart';

/// Bandeau de l'état de l'alerte, lisible sur la course et sur « Disponible » même quand le
/// chauffeur a quitté l'écran d'alerte, et après un redémarrage (L1-SAF-01, partie chauffeur 2) :
/// - alerte gardée sur le téléphone : « Alerte en attente d'envoi » (jamais « envoyée ») ;
/// - alerte partie plus tard, sur la réponse du cœur : « Alerte envoyée à l'opérateur » ;
/// - refus définitif (course terminée entre-temps, par exemple) : « Alerte non envoyée » et la
///   raison ; ou envoi dont l'issue est inconnue.
///
/// « Compris » retire un résultat lu ; une alerte gardée se retire seule quand elle part. Le
/// bandeau ne bloque aucun geste de la course.
class AlertStatusStrip extends ConsumerWidget {
  const AlertStatusStrip({super.key, required this.state, this.canResend = false});

  final AlertState state;

  /// Vrai quand l'écran qui porte le bandeau offre le bouton « Alerte » (course en cours) : le
  /// texte d'un envoi non confirmé invite alors à le toucher. Faux sur « Disponible ».
  final bool canResend;

  static const Color _background = Color(0xFF262626);

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final AlertFailure failure = state.failure ?? AlertFailure.unexpected;
    final (IconData icon, String title, String? text) = switch (state.phase) {
      AlertPhase.sent => (Icons.verified_user_outlined, l10n.alertSentTitle, null),
      AlertPhase.failed when failure.canRetry => (
        Icons.help_outline,
        l10n.alertUncertainTitle,
        canResend ? l10n.alertStripUnconfirmed : l10n.alertStripUnconfirmedNoButton,
      ),
      AlertPhase.failed => (
        Icons.error_outline,
        l10n.alertFailedTitle,
        alertFailureText(l10n, failure),
      ),
      _ => (Icons.schedule, l10n.alertQueuedTitle, l10n.alertStripQueuedText),
    };
    final bool seen = state.phase == AlertPhase.sent || state.phase == AlertPhase.failed;
    final TextStyle titleStyle = theme.bodyMedium!.copyWith(
      color: FidjuColors.white,
      fontSize: 15,
      fontWeight: FontWeight.w800,
    );
    final TextStyle textStyle = theme.bodyMedium!.copyWith(
      color: FidjuColors.white,
      fontSize: 14.5,
      fontWeight: FontWeight.w600,
    );
    return Semantics(
      liveRegion: true,
      container: true,
      child: ClipRRect(
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        child: ColoredBox(
          color: _background,
          child: IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                const ColoredBox(color: FidjuColors.red, child: SizedBox(width: 6)),
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: FidjuSpacing.lg,
                      vertical: FidjuSpacing.md,
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: <Widget>[
                            ExcludeSemantics(child: Icon(icon, color: FidjuColors.yellow, size: 24)),
                            const SizedBox(width: FidjuSpacing.md),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: <Widget>[
                                  Text(title, style: titleStyle),
                                  if (text != null) ...<Widget>[
                                    const SizedBox(height: FidjuSpacing.xs),
                                    Text(text, style: textStyle),
                                  ],
                                ],
                              ),
                            ),
                          ],
                        ),
                        if (seen)
                          Align(
                            alignment: AlignmentDirectional.centerEnd,
                            child: Semantics(
                              button: true,
                              label: l10n.alertStripSeenSemantics,
                              excludeSemantics: true,
                              child: TextButton(
                                onPressed: ref.read(alertControllerProvider.notifier).acknowledge,
                                style: TextButton.styleFrom(
                                  minimumSize: const Size(64, 48),
                                  foregroundColor: FidjuColors.yellow,
                                ),
                                child: Text(
                                  l10n.alertStripSeen,
                                  style: textStyle.copyWith(
                                    color: FidjuColors.yellow,
                                    fontWeight: FontWeight.w800,
                                    decoration: TextDecoration.underline,
                                    decorationColor: FidjuColors.yellow,
                                  ),
                                ),
                              ),
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Bandeau de l'alerte à poser dans le `banner` d'un écran, `null` quand il n'y a rien à dire
/// (aucune alerte, ou l'écran d'alerte est ouvert).
Widget? alertStatusStrip(WidgetRef ref, {bool canResend = false}) {
  final AlertState state = ref.watch(alertControllerProvider);
  return state.showsNotice ? AlertStatusStrip(state: state, canResend: canResend) : null;
}

/// Empile deux bandeaux, [top] au-dessus de [bottom] ; `null` s'il n'y en a aucun. L'alerte va
/// au-dessus de « Hors réseau » : c'est la plus urgente.
Widget? stackBanners(Widget? top, Widget? bottom) {
  if (top == null) return bottom;
  if (bottom == null) return top;
  return Column(
    mainAxisSize: MainAxisSize.min,
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: <Widget>[top, const SizedBox(height: FidjuSpacing.sm), bottom],
  );
}
