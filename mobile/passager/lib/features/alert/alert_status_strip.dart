import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/tracking/ride_tracking.dart';
import 'alert_controller.dart';
import 'alert_flow.dart' show alertFailureText;
import 'alert_models.dart';
import 'alert_queue.dart';
import 'alert_state.dart';

/// État de l'alerte de la course [rideId] (`null` : quelle que soit la course), lisible quand la
/// confirmation est fermée et après un redémarrage (L1-SAF-01, partie passager 2). Posé sur le
/// suivi, sur « Course payée » et, sans course, sur l'accueil ([HomeAlertNotice]) :
/// - alerte gardée sur le téléphone : « Alerte en attente d'envoi » (jamais « envoyée ») ;
/// - alerte partie plus tard, sur la réponse `201` du cœur : « Alerte envoyée » ;
/// - refus définitif (course terminée entre-temps, par exemple), alerte trop ancienne, ou envoi
///   dont l'issue est inconnue : « Alerte non envoyée » ou « Envoi non confirmé », et la raison.
///
/// Vide quand il n'y a rien à dire, ou que l'alerte suivie est celle d'une autre course que
/// [rideId].
/// [canResend] : le suivi offre encore le bouton « Alerte » (course `ACCEPTEE` à `EN_COURSE`).
/// « Compris » retire un résultat lu ; une alerte gardée se retire seule quand elle part. Le
/// bandeau ne bloque aucun geste du suivi.
class AlertNotice extends ConsumerWidget {
  const AlertNotice({super.key, required this.rideId, this.canResend = false});

  final String? rideId;
  final bool canResend;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    // 409 RIDE_NOT_ACTIVE reçu écran d'alerte fermé : la course est relue, le suivi montrera son
    // vrai statut (la fenêtre d'alerte le fait déjà quand elle est ouverte).
    ref.listen<AlertState>(alertControllerProvider, (AlertState? previous, AlertState next) {
      // Sans course (accueil), il n'y a pas de suivi à relire.
      if (rideId != null &&
          !next.screenOpen &&
          next.failure == AlertFailure.notActive &&
          previous?.failure != AlertFailure.notActive) {
        unawaited(ref.read(rideTrackingProvider.notifier).refresh());
      }
    });
    final AlertState state = ref.watch(alertControllerProvider);
    if (!state.showsNotice || (rideId != null && state.rideId != rideId)) {
      return const SizedBox.shrink();
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.lg),
      child: _AlertStrip(state: state, canResend: canResend),
    );
  }
}

/// [AlertNotice] de l'accueil : la course d'une alerte gardée peut être close quand l'app est
/// rouverte, et le suivi ne s'ouvre alors plus ; le passager doit quand même lire que son alerte
/// attend, qu'elle est partie ou qu'elle ne l'est pas. Vide sans file locale.
class HomeAlertNotice extends ConsumerWidget {
  const HomeAlertNotice({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(alertQueueProvider) == null
      ? const SizedBox.shrink()
      : const AlertNotice(rideId: null);
}

class _AlertStrip extends ConsumerWidget {
  const _AlertStrip({required this.state, required this.canResend});

  final AlertState state;
  final bool canResend;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final AlertFailure failure = state.failure ?? AlertFailure.unexpected;
    final (IconData icon, String title, String text) = switch (state.phase) {
      AlertPhase.sent => (Icons.verified_user_outlined, l10n.alertSentTitle, l10n.alertSentText),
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
    return Semantics(
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        key: const ValueKey<String>('alert-notice'),
        decoration: BoxDecoration(
          color: FidjuColors.redLight,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
          border: Border.all(color: FidjuColors.red, width: 2),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  ExcludeSemantics(child: Icon(icon, color: FidjuColors.red, size: 24)),
                  const SizedBox(width: FidjuSpacing.md),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Semantics(
                          header: true,
                          child: Text(
                            title,
                            style: theme.titleLarge!.copyWith(color: FidjuColors.black),
                          ),
                        ),
                        const SizedBox(height: FidjuSpacing.xs),
                        Text(
                          text,
                          key: const ValueKey<String>('alert-notice-text'),
                          style: theme.bodyLarge!.copyWith(color: FidjuColors.black),
                        ),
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
                    onTap: ref.read(alertControllerProvider.notifier).acknowledge,
                    child: TextButton(
                      key: const ValueKey<String>('alert-notice-seen'),
                      onPressed: ref.read(alertControllerProvider.notifier).acknowledge,
                      style: TextButton.styleFrom(
                        minimumSize: Size(
                          FidjuMetrics.touchTarget(context),
                          FidjuMetrics.touchTarget(context),
                        ),
                        foregroundColor: FidjuColors.black,
                      ),
                      child: Text(
                        l10n.alertStripSeen,
                        style: theme.labelLarge!.copyWith(
                          color: FidjuColors.black,
                          fontWeight: FontWeight.w800,
                          decoration: TextDecoration.underline,
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
