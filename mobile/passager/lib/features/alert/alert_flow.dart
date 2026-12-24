import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/tracking/ride_tracking.dart';
import 'alert_controller.dart';
import 'alert_models.dart';
import 'alert_sent_screen.dart';
import 'alert_state.dart';

/// Voile noir à 55 % derrière la confirmation (charte, section 5).
const Color _scrim = Color(0x8C000000);

/// Ouvre la confirmation de l'alerte de la course [rideId] par-dessus le suivi.
/// À appeler seulement pour une course `ACCEPTEE`, `SUR_PLACE` ou `EN_COURSE`
/// (ADR 0024). Rien n'est envoyé avant « Oui, envoyer l'alerte ».
///
/// Remet le parcours à la confirmation AVANT d'ouvrir la fenêtre : jamais l'état
/// d'une alerte précédente. Sur `201`, la fenêtre se ferme et « Alerte envoyée »
/// prend l'écran ; « Retour au suivi » y ramène.
Future<void> openPassengerAlert(BuildContext context, String rideId) async {
  final ProviderContainer container = ProviderScope.containerOf(context, listen: false);
  final AlertController controller = container.read(alertControllerProvider.notifier)
    ..open(rideId);
  final NavigatorState navigator = Navigator.of(context);
  final bool? sent = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    barrierColor: _scrim,
    builder: (BuildContext dialogContext) => const _AlertDialog(),
  );
  controller.close();
  if (sent == true && navigator.mounted) {
    await navigator.push(
      MaterialPageRoute<void>(builder: (BuildContext routeContext) => const AlertSentScreen()),
    );
  }
}

/// Fenêtre de confirmation, puis des échecs : le passager y voit toujours si
/// l'alerte est partie ou non. Ne fait aucun appel réseau : tout passe par
/// [AlertController].
class _AlertDialog extends ConsumerWidget {
  const _AlertDialog();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AlertState state = ref.watch(alertControllerProvider);
    final AlertController controller = ref.read(alertControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);

    ref.listen<AlertState>(alertControllerProvider, (AlertState? previous, AlertState next) {
      // 201 : la fenêtre cède la place à « Alerte envoyée ».
      if (next.phase == AlertPhase.sent && previous?.phase != AlertPhase.sent) {
        Navigator.of(context).pop(true);
      }
      // Fin de session ou autre compte : l'état est vidé, la fenêtre se ferme.
      // Déjà fermée (201, puis remise à zéro par `close`) : rien à refermer.
      // Session expirée avec une alerte en attente : la fenêtre laisse la place à l'écran du
      // numéro, où le bandeau la dit.
      final bool cleared = next.rideId == null && previous?.rideId != null;
      final bool awaitingLogin =
          next.session == AlertSessionStatus.awaitingLogin &&
          previous?.session != AlertSessionStatus.awaitingLogin;
      if (cleared || awaitingLogin) {
        if (ModalRoute.of(context)?.isCurrent ?? false) Navigator.of(context).pop(false);
        return;
      }
      // 409 RIDE_NOT_ACTIVE : la course est relue, le suivi montrera son vrai statut.
      if (next.failure == AlertFailure.notActive && previous?.failure != AlertFailure.notActive) {
        unawaited(ref.read(rideTrackingProvider.notifier).refresh());
      }
    });

    final bool sending = state.phase == AlertPhase.sending;
    final bool failed = state.phase == AlertPhase.failed;
    // Gardée sur le téléphone, pas encore reçue par le cœur : jamais présentée comme envoyée.
    final bool queued = state.phase == AlertPhase.queued;
    final AlertFailure? failure = state.failure;
    final bool canRetry =
        failed && state.session == AlertSessionStatus.open && (failure?.canRetry ?? false);
    final String title = queued
        ? l10n.alertQueuedTitle
        : failed
        ? (canRetry ? l10n.alertUncertainTitle : l10n.alertFailedTitle)
        : l10n.alertConfirmTitle;
    final String body = queued
        ? (state.offline ? l10n.alertQueuedTextOffline : l10n.alertQueuedTextOnline)
        : failed
        ? alertFailureText(l10n, failure ?? AlertFailure.unexpected)
        : l10n.alertConfirmText;
    // Sans réseau, avec la file locale : le bouton reste actif et la raison le dit.
    final bool offlineKept = !failed && !queued && state.keepsOffline && state.offline;

    // Pendant l'envoi, le geste « retour » du système ne ferme pas la fenêtre : le
    // passager verrait le suivi sans savoir si l'alerte est partie.
    return PopScope(
      canPop: !sending,
      child: Dialog(
        backgroundColor: FidjuColors.white,
        insetPadding: const EdgeInsets.all(FidjuSpacing.lg),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.dialog)),
        child: Semantics(
          scopesRoute: true,
          namesRoute: true,
          explicitChildNodes: true,
          label: title,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 400),
            child: SingleChildScrollView(
              key: const ValueKey<String>('alert-dialog'),
              padding: const EdgeInsets.all(FidjuSpacing.xxl),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  Center(
                    child: _RoundIcon(
                      icon: queued
                          ? Icons.schedule
                          : !failed
                          ? Icons.warning_amber_rounded
                          : (canRetry ? Icons.help_outline : Icons.error_outline),
                    ),
                  ),
                  const SizedBox(height: FidjuSpacing.lg),
                  Semantics(
                    header: true,
                    child: Text(title, textAlign: TextAlign.center, style: text.headlineLarge),
                  ),
                  const SizedBox(height: FidjuSpacing.md),
                  Text(
                    body,
                    key: const ValueKey<String>('alert-dialog-text'),
                    textAlign: TextAlign.center,
                    style: text.bodyLarge,
                  ),
                  if (offlineKept) ...<Widget>[
                    const SizedBox(height: FidjuSpacing.md),
                    Text(
                      l10n.alertOfflineQueuedReason,
                      key: const ValueKey<String>('alert-dialog-offline-reason'),
                      textAlign: TextAlign.center,
                      style: text.bodyLarge!.copyWith(fontWeight: FontWeight.w600),
                    ),
                  ],
                  const SizedBox(height: FidjuSpacing.xxl),
                  if (!queued && (!failed || canRetry)) ...<Widget>[
                    if (state.canSend)
                      FidjuButton(
                        key: const ValueKey<String>('alert-send'),
                        label: failed ? l10n.alertRetry : l10n.alertSend,
                        icon: Icons.warning_amber_rounded,
                        variant: FidjuButtonVariant.danger,
                        onPressed: () => unawaited(controller.send()),
                      )
                    else
                      // Sans réseau, ou pendant l'envoi : la raison est écrite sous le bouton,
                      // à 16,5 px (charte), ce que le composant partagé ne fait pas (12,5 px).
                      _InactiveSendButton(
                        key: const ValueKey<String>('alert-send'),
                        label: failed ? l10n.alertRetry : l10n.alertSend,
                        reason: sending ? l10n.alertSending : l10n.alertOfflineReason,
                        busy: sending,
                      ),
                    const SizedBox(height: FidjuSpacing.md),
                  ],
                  if (!sending)
                    FidjuButton(
                      key: const ValueKey<String>('alert-cancel'),
                      label: failed || queued ? l10n.alertBackToTracking : l10n.alertCancel,
                      variant: FidjuButtonVariant.secondary,
                      onPressed: () => Navigator.of(context).pop(false),
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// « Oui, envoyer l'alerte » inactif, avec sa raison dessous. Même aspect qu'un
/// [FidjuButton] inactif (fond `gray200`, texte `gray600`), mais la raison se lit à la
/// taille du corps (16,5 px, 600 : « Bouton inactif avec sa raison » de la charte), car
/// c'est un geste de sécurité. Bouton et raison forment un seul élément pour les
/// lecteurs d'écran, qui lisent le libellé puis la raison.
class _InactiveSendButton extends StatelessWidget {
  const _InactiveSendButton({
    super.key,
    required this.label,
    required this.reason,
    required this.busy,
  });

  final String label;
  final String reason;

  /// Envoi en cours : un anneau jaune sur disque noir précède la raison.
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final TextStyle labelStyle = text.labelLarge!.copyWith(
      color: FidjuColors.gray600,
      fontWeight: FontWeight.w700,
    );
    return MergeSemantics(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          TextButton(
            onPressed: null,
            style: ButtonStyle(
              minimumSize: WidgetStatePropertyAll<Size>(
                Size(FidjuMetrics.touchTarget(context), FidjuMetrics.buttonHeight(context)),
              ),
              padding: const WidgetStatePropertyAll<EdgeInsets>(
                EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
              ),
              backgroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.gray200),
              foregroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.gray600),
              textStyle: WidgetStatePropertyAll<TextStyle>(labelStyle),
              shape: WidgetStatePropertyAll<OutlinedBorder>(
                RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
              ),
            ),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: <Widget>[
                const ExcludeSemantics(child: Icon(Icons.warning_amber_rounded, size: 24)),
                const SizedBox(width: FidjuSpacing.sm),
                Flexible(child: Text(label, textAlign: TextAlign.center, style: labelStyle)),
              ],
            ),
          ),
          const SizedBox(height: FidjuSpacing.sm),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: <Widget>[
              if (busy) ...<Widget>[
                ExcludeSemantics(
                  child: Container(
                    padding: const EdgeInsets.all(FidjuSpacing.xs),
                    decoration: const BoxDecoration(
                      color: FidjuColors.black,
                      shape: BoxShape.circle,
                    ),
                    child: const SizedBox.square(
                      dimension: 20,
                      child: CircularProgressIndicator(
                        color: FidjuColors.yellow,
                        backgroundColor: FidjuColors.black,
                        strokeWidth: 3,
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: FidjuSpacing.sm),
              ],
              Flexible(
                child: Text(
                  reason,
                  key: const ValueKey<String>('alert-send-reason'),
                  textAlign: TextAlign.center,
                  style: text.bodyLarge!.copyWith(fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// Pastille ronde de la fenêtre : alerte à la confirmation, horloge quand l'alerte est gardée,
/// point d'interrogation quand l'envoi n'est pas confirmé, point d'exclamation quand il est
/// refusé.
class _RoundIcon extends StatelessWidget {
  const _RoundIcon({required this.icon});

  final IconData icon;

  @override
  Widget build(BuildContext context) {
    return ExcludeSemantics(
      child: DecoratedBox(
        decoration: const BoxDecoration(color: FidjuColors.redLight, shape: BoxShape.circle),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          child: Icon(icon, color: FidjuColors.red, size: 32),
        ),
      ),
    );
  }
}

/// Texte d'un échec de l'alerte, d'après le fichier de traduction. Les refus du cœur
/// disent que l'alerte n'a pas été envoyée ; les autres échecs ne tranchent pas.
String alertFailureText(AppLocalizations l10n, AlertFailure failure) => switch (failure) {
  AlertFailure.notActive => l10n.alertFailureNotActive,
  AlertFailure.forbidden => l10n.alertFailureForbidden,
  AlertFailure.sessionRequired => l10n.alertFailureSessionRequired,
  AlertFailure.notFound => l10n.alertFailureNotFound,
  AlertFailure.refused => l10n.alertFailureRefused,
  AlertFailure.accountDisabled => l10n.alertFailureAccountDisabled,
  AlertFailure.expired => l10n.alertFailureExpired,
  AlertFailure.network => l10n.alertFailureNetwork,
  AlertFailure.serverBusy => l10n.alertFailureServerBusy,
  AlertFailure.inProgress => l10n.alertFailureInProgress,
  AlertFailure.unexpected => l10n.alertFailureUnexpected,
};
