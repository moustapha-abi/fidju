import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_state.dart';
import '../ride/widgets/offline_strip.dart';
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
/// seulement pour une course `EN_COURSE` (L1-SAF-01, parties chauffeur 1 et 2).
///
/// Remet le parcours à la confirmation AVANT de poser l'écran, sauf pour une alerte déjà
/// gardée dans la file pour cette course : le chauffeur en retrouve alors l'état et n'en crée
/// pas une seconde. À la fermeture, une alerte gardée reste suivie et se lit sur la course.
Future<void> openAlertScreen(BuildContext context, String rideId, {bool hailed = false}) async {
  final ProviderContainer container = ProviderScope.containerOf(context, listen: false);
  container.read(alertControllerProvider.notifier).open(rideId);
  try {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (BuildContext routeContext) => AlertScreen(hailed: hailed)),
    );
  } finally {
    try {
      container.read(alertControllerProvider.notifier).leave();
    } on Object {
      // Conteneur déjà fermé (fin de l'app ou d'un test) : rien à rendre.
    }
  }
}

/// Parcours de l'alerte du chauffeur : confirmation « Déclencher une alerte ? »,
/// envoi, « Alerte en attente d'envoi » (gardée dans la file locale), « Alerte envoyée »
/// (seulement sur la réponse du cœur), ou échec (L1-SAF-01, parties chauffeur 1 et 2).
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
      AlertPhase.queued => _queued(context, state, l10n, back),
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
          Text(state.offline ? l10n.alertConfirmTextOffline : l10n.alertConfirmText, textAlign: TextAlign.center, style: theme.bodyLarge),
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
        // Sans réseau : la raison est écrite au-dessus du bouton, qui reste actif : l'alerte est
        // gardée sur le téléphone et part au retour du réseau.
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

  /// « Alerte en attente d'envoi » : l'alerte est gardée dans la file locale, le cœur ne l'a pas
  /// reçue. Jamais « envoyée ». Pas de « Appeler l'opérateur » : aucun numéro n'est servi à
  /// l'app (question ouverte de L1-SAF-01, voir la pull request).
  Widget _queued(BuildContext context, AlertState state, AppLocalizations l10n, VoidCallback back) =>
      _statusScreen(
        context,
        l10n,
        back,
        banner: state.offline ? RideOfflineStrip(message: l10n.alertOfflineBanner) : null,
        pill: l10n.alertQueuedPill,
        pillColor: FidjuColors.red,
        icon: state.offline ? Icons.wifi_off_outlined : Icons.schedule,
        iconColor: FidjuColors.black,
        cardColor: FidjuColors.yellowLight,
        cardBorder: FidjuColors.yellow,
        title: l10n.alertQueuedTitle,
        text: state.offline ? l10n.alertQueuedTextOffline : l10n.alertQueuedTextOnline,
      );

  /// « Alerte envoyée » : seulement après la réponse `201` du cœur. Le texte ne promet aucun
  /// rappel et il n'y a pas de « Appeler l'opérateur » (aucun numéro n'est servi à l'app).
  Widget _sent(BuildContext context, AppLocalizations l10n, VoidCallback back) => _statusScreen(
    context,
    l10n,
    back,
    pill: l10n.alertSentPill,
    pillColor: FidjuColors.red,
    icon: Icons.verified_user_outlined,
    iconColor: FidjuColors.red,
    cardColor: FidjuColors.redLight,
    title: l10n.alertSentTitle,
    text: l10n.alertSentText,
  );

  /// Gabarit « course » d'une alerte gardée ou envoyée : pastille, carte, « Revenir à la
  /// course ».
  Widget _statusScreen(
    BuildContext context,
    AppLocalizations l10n,
    VoidCallback back, {
    Widget? banner,
    required String pill,
    required Color pillColor,
    required IconData icon,
    required Color iconColor,
    required Color cardColor,
    Color? cardBorder,
    required String title,
    required String text,
  }) {
    final TextTheme theme = FidjuTypography.of(context);
    return RideScaffold(
      banner: banner,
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
                  color: pillColor,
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
                          pill,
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
              color: cardColor,
              borderRadius: BorderRadius.circular(FidjuRadii.card),
              border: cardBorder == null ? null : Border.all(color: cardBorder, width: 2),
            ),
            child: Padding(
              padding: const EdgeInsets.all(FidjuSpacing.lg),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      ExcludeSemantics(child: Icon(icon, color: iconColor, size: 30)),
                      const SizedBox(width: FidjuSpacing.md),
                      Expanded(
                        child: Semantics(
                          header: true,
                          child: Text(
                            title,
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
                  Text(text, style: theme.bodyLarge!.copyWith(color: FidjuColors.black)),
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
