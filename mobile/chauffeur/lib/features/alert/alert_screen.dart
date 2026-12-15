import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import '../service/widgets/offline_strip.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';
import 'alert_controller.dart';
import 'alert_models.dart';
import 'alert_state.dart';
import 'widgets/alert_button.dart';

/// Ouvre l'écran d'alerte de la course [rideId] par-dessus la course. À appeler
/// seulement pour une course `EN_COURSE` (L1-SAF-01, première partie chauffeur).
///
/// Remet le parcours à la confirmation AVANT de poser l'écran : jamais l'état d'une
/// alerte précédente, même une image.
Future<void> openAlertScreen(BuildContext context, String rideId, {bool hailed = false}) {
  ProviderScope.containerOf(context, listen: false)
      .read(alertControllerProvider.notifier)
      .open(rideId);
  return Navigator.of(context).push(
    MaterialPageRoute<void>(builder: (BuildContext routeContext) => AlertScreen(hailed: hailed)),
  );
}

/// Parcours de l'alerte du chauffeur : confirmation « Déclencher une alerte ? »,
/// envoi, « Alerte envoyée », ou échec (L1-SAF-01, première partie chauffeur).
///
/// Ne fait aucun appel réseau : tout passe par [AlertController]. « Annuler » et
/// « Revenir à la course » ferment l'écran sans rien envoyer.
class AlertScreen extends ConsumerWidget {
  const AlertScreen({super.key, this.hailed = false});

  /// Course hélée : aucun passager n'est identifié dans FIDJU, la confirmation ne
  /// montre que « Vous ». Ne sert que tant que l'origine de la course n'est pas connue : celle
  /// du cœur prime ([isHailedOrigin]) et, si elle arrive écran ouvert, le texte suit.
  final bool hailed;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AlertState state = ref.watch(alertControllerProvider);
    final AlertController controller = ref.read(alertControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final String? alertRideId = state.rideId;
    final RideOrigin? origin = ref.watch(
      rideControllerProvider.select(
        (RideState rides) => rides.ride?.id == alertRideId ? rides.ride?.origin : null,
      ),
    );
    final bool hailedRide = isHailedOrigin(origin, flag: hailed);
    void back() => unawaited(Navigator.of(context).maybePop());

    final Widget screen = switch (state.phase) {
      AlertPhase.confirm || AlertPhase.sending => _confirm(
        context,
        state,
        controller,
        l10n,
        back,
        hailedRide,
      ),
      AlertPhase.failed => _failed(context, state, controller, l10n, back),
      AlertPhase.sent => _sent(context, l10n, back),
    };
    // Pendant l'envoi, le geste « retour » du système ne ferme pas l'écran : le chauffeur
    // verrait la course sans savoir si l'alerte est partie.
    return PopScope(canPop: state.phase != AlertPhase.sending, child: screen);
  }

  Widget _confirm(
    BuildContext context,
    AlertState state,
    AlertController controller,
    AppLocalizations l10n,
    VoidCallback back,
    bool hailedRide,
  ) {
    final TextTheme theme = FidjuTypography.of(context);
    final bool sending = state.phase == AlertPhase.sending;
    return ServiceScaffold(
      banner: state.offline ? OfflineStrip(message: l10n.alertOfflineBanner) : null,
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          const ServiceRoundIcon(
            icon: Icons.warning_amber_rounded,
            color: FidjuColors.red,
            background: FidjuColors.redLight,
            border: FidjuColors.redLight,
          ),
          const SizedBox(height: FidjuSpacing.md),
          Semantics(
            header: true,
            child: Text(
              l10n.alertConfirmTitle,
              textAlign: TextAlign.center,
              style: theme.headlineLarge,
            ),
          ),
          const SizedBox(height: FidjuSpacing.md),
          Text(l10n.alertConfirmText, textAlign: TextAlign.center, style: theme.bodyLarge),
          const SizedBox(height: FidjuSpacing.lg),
          _ReceivesRow(icon: Icons.format_list_bulleted, label: l10n.alertReceivesRide),
          const SizedBox(height: FidjuSpacing.sm),
          _ReceivesRow(
            icon: hailedRide ? Icons.person_outline : Icons.group_outlined,
            label: hailedRide ? l10n.alertReceivesDriverOnly : l10n.alertReceivesPeople,
          ),
        ],
      ),
      actions: <Widget>[
        // Sans réseau : la raison est écrite au-dessus du bouton inactif.
        if (state.offline) ...<Widget>[
          ReasonLine(text: l10n.alertOfflineReason),
          const SizedBox(height: FidjuSpacing.xs),
        ],
        AlertDangerButton(
          label: sending ? l10n.alertSending : l10n.alertSend,
          keyGesture: true,
          busy: sending,
          onPressed: state.canSend ? () => unawaited(controller.send()) : null,
        ),
        ServiceButton(
          label: l10n.alertCancel,
          kind: ServiceButtonKind.secondary,
          onPressed: sending ? null : back,
        ),
      ],
    );
  }

  Widget _failed(
    BuildContext context,
    AlertState state,
    AlertController controller,
    AppLocalizations l10n,
    VoidCallback back,
  ) {
    final AlertFailure failure = state.failure ?? AlertFailure.unexpected;
    final bool retry = failure.canRetry;
    return ServiceScaffold(
      banner: state.offline ? OfflineStrip(message: l10n.alertOfflineBanner) : null,
      body: ServiceNotice(
        icon: retry ? Icons.help_outline : Icons.error_outline,
        iconColor: FidjuColors.black,
        title: retry ? l10n.alertUncertainTitle : l10n.alertFailedTitle,
        text: alertFailureText(l10n, failure),
        traceId: state.traceId,
      ),
      actions: <Widget>[
        if (retry) ...<Widget>[
          if (state.offline) ...<Widget>[
            ReasonLine(text: l10n.alertOfflineReason),
            const SizedBox(height: FidjuSpacing.xs),
          ],
          ServiceButton(
            label: l10n.alertRetry,
            onPressed: state.canSend ? () => unawaited(controller.send()) : null,
          ),
          ServiceButton(
            label: l10n.alertBackToRide,
            kind: ServiceButtonKind.secondary,
            onPressed: back,
          ),
        ] else
          ServiceButton(label: l10n.alertBackToRide, onPressed: back),
      ],
    );
  }

  Widget _sent(BuildContext context, AppLocalizations l10n, VoidCallback back) {
    final TextTheme theme = FidjuTypography.of(context);
    // Pas de « Appeler l'opérateur » dans cette partie : le numéro n'est pas fourni
    // à l'app (question ouverte, voir la pull request). Le texte ne promet aucun rappel.
    return RideScaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: Semantics(
              liveRegion: true,
              container: true,
              child: DecoratedBox(
                decoration: BoxDecoration(
                  color: FidjuColors.red,
                  borderRadius: BorderRadius.circular(FidjuRadii.dialog * 2),
                ),
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: FidjuSpacing.lg,
                    vertical: FidjuSpacing.sm,
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: <Widget>[
                      const ExcludeSemantics(
                        child: SizedBox.square(
                          dimension: 12,
                          child: DecoratedBox(
                            decoration: BoxDecoration(
                              color: FidjuColors.white,
                              shape: BoxShape.circle,
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(width: FidjuSpacing.sm),
                      Flexible(
                        child: Text(
                          l10n.alertSentPill,
                          style: theme.labelLarge!.copyWith(color: FidjuColors.white),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
          const SizedBox(height: FidjuSpacing.lg),
          DecoratedBox(
            decoration: BoxDecoration(
              color: FidjuColors.redLight,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      const ExcludeSemantics(
                        child: Icon(Icons.verified_user_outlined, color: FidjuColors.red, size: 30),
                      ),
                      const SizedBox(width: FidjuSpacing.md),
                      Expanded(
                        child: Semantics(
                          header: true,
                          child: Text(
                            l10n.alertSentTitle,
                            style: theme.headlineLarge!.copyWith(
                              color: FidjuColors.black,
                              fontSize: 22,
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: FidjuSpacing.sm),
                  Text(
                    l10n.alertSentText,
                    style: theme.bodyLarge!.copyWith(color: FidjuColors.black),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
      actions: <Widget>[
        RideButton(label: l10n.alertBackToRide, secondary: true, onPressed: back),
      ],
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
  AlertFailure.network => l10n.alertFailureNetwork,
  AlertFailure.serverBusy => l10n.alertFailureServerBusy,
  AlertFailure.inProgress => l10n.alertFailureInProgress,
  AlertFailure.unexpected => l10n.alertFailureUnexpected,
};

/// Ligne « ce que l'opérateur reçoit » : 48 dp au moins, pictogramme rouge et libellé.
class _ReceivesRow extends StatelessWidget {
  const _ReceivesRow({required this.icon, required this.label});

  final IconData icon;
  final String label;

  @override
  Widget build(BuildContext context) => ConstrainedBox(
    constraints: const BoxConstraints(minHeight: 48),
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.gray200, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.md),
        child: Row(
          children: <Widget>[
            ExcludeSemantics(child: Icon(icon, color: FidjuColors.red, size: 24)),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Text(
                label,
                style: FidjuTypography.of(context).bodyLarge!.copyWith(
                  fontWeight: FontWeight.w700,
                  color: FidjuColors.black,
                ),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}
