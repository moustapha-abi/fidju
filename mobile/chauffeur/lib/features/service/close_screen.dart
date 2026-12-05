import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import 'close_controller.dart';
import 'close_gateway.dart';
import 'close_state.dart';
import 'service_format.dart';
import 'shift_gateway.dart';
import 'shift_models.dart';
import 'shift_summary.dart';
import 'widgets/odometer_input.dart';
import 'widgets/offline_strip.dart';
import 'widgets/service_button.dart';
import 'widgets/service_notice.dart';
import 'widgets/service_scaffold.dart';

/// Parcours de fermeture du service de l'app chauffeur : kilométrage de fin,
/// envoi, refus ou mise en file, puis récapitulatif et fin de session
/// (L1-DRV-01, partie fermeture). Ne fait aucun appel réseau : tout passe par
/// [CloseController].
class CloseShiftView extends ConsumerWidget {
  const CloseShiftView({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final CloseState state = ref.watch(closeControllerProvider);
    final CloseController controller = ref.read(closeControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);

    final VehicleInfo? vehicle = state.shift?.vehicle;
    // Jamais de texte de remplacement : sans véhicule lu, le côté droit reste vide.
    final String? vehicleTitle = vehicle == null
        ? null
        : vehicle.fleetNumber != null
        ? l10n.serviceHeaderVehicleFleet(vehicle.fleetNumber!)
        : vehicle.plateNumber;
    final String? vehicleSubtitle = vehicle?.fleetNumber == null ? null : vehicle!.plateNumber;

    Widget scaffold({
      required Widget body,
      List<Widget> actions = const <Widget>[],
      bool offlineBanner = false,
    }) => ServiceScaffold(
      vehicleTitle: vehicleTitle,
      vehicleSubtitle: vehicleSubtitle,
      body: body,
      actions: actions,
      banner: offlineBanner ? OfflineStrip(message: l10n.serviceOfflineBanner) : null,
    );

    final Widget screen = switch (state.phase) {
      // Jamais rendu : l'écran de service ne délègue qu'une fois la fermeture ouverte.
      ClosePhase.idle => const SizedBox.shrink(),
      ClosePhase.odometer => _odometer(context, state, controller, scaffold),
      ClosePhase.odometerWarning => _warning(context, state, controller, scaffold),
      ClosePhase.sending => scaffold(
        body: Padding(
          padding: const EdgeInsets.only(top: FidjuSpacing.xxxl),
          child: Center(child: ServiceBusy(message: l10n.closeSending)),
        ),
      ),
      ClosePhase.queued => scaffold(
        // Rien n'a été accepté : le bandeau dit l'état du réseau, le texte dit la suite.
        // Pas de montant de remise : le téléphone ne connaît pas les encaissements.
        offlineBanner: true,
        body: ServiceNotice(
          icon: Icons.schedule,
          iconColor: FidjuColors.black,
          title: l10n.closeQueuedTitle,
          text: l10n.closeQueuedText,
          extra: l10n.serviceQueuedKeepOn,
        ),
        actions: <Widget>[
          ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
        ],
      ),
      ClosePhase.expired => scaffold(
        body: ServiceNotice(
          icon: Icons.error_outline,
          iconColor: FidjuColors.red,
          title: l10n.closeExpiredTitle,
          text: l10n.closeExpiredText,
        ),
        // Rien n'est en attente : le geste est de recommencer la fermeture.
        actions: <Widget>[
          ServiceButton(
            label: l10n.serviceCloseShift,
            onPressed: () => controller.start(state.shift!),
          ),
          ServiceButton(
            label: l10n.serviceCloseBackToService,
            kind: ServiceButtonKind.secondary,
            onPressed: controller.cancel,
          ),
        ],
      ),
      ClosePhase.uncertain => scaffold(
        body: ServiceNotice(
          icon: Icons.help_outline,
          iconColor: FidjuColors.black,
          title: l10n.serviceUncertainTitle,
          text: l10n.closeUncertainText,
        ),
        // « Actualiser » relit le service ; pas de « Réessayer », qui lancerait une
        // seconde fermeture avec une nouvelle clé.
        actions: <Widget>[
          ServiceButton(label: l10n.serviceRefresh, onPressed: controller.reload),
        ],
      ),
      ClosePhase.refused => _refused(context, state, controller, scaffold),
      ClosePhase.closed || ClosePhase.signingOut => _closed(context, ref, state, controller, scaffold),
    };

    // Le geste « retour » du système recule d'une étape ; il ne ferme jamais l'app
    // au milieu de la fermeture et n'envoie rien.
    return PopScope(
      canPop: state.phase == ClosePhase.idle,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (didPop) return;
        if (state.phase == ClosePhase.odometerWarning) {
          controller.correctOdometer();
        } else {
          controller.cancel();
        }
      },
      child: screen,
    );
  }
}

typedef _ScaffoldBuilder =
    Widget Function({required Widget body, List<Widget> actions, bool offlineBanner});

/// Texte du dernier refus ou échec, d'après le fichier de traduction.
String closeFailureText(AppLocalizations l10n, CloseState state) => switch (state.failure) {
  CloseFailure.odometerMissing => l10n.serviceFailureOdometerMissing,
  CloseFailure.odometerInvalid => l10n.closeFailureOdometerInvalid(
    formatKmWithUnit(state.referenceKm ?? 0),
  ),
  CloseFailure.rideInProgress => l10n.closeFailureRideInProgress,
  CloseFailure.wavePaymentPending => l10n.closeFailureWavePaymentPending,
  CloseFailure.shiftNotFound => l10n.closeFailureShiftNotFound,
  CloseFailure.sessionRequired => l10n.closeFailureSessionRequired,
  CloseFailure.tabletRefused => l10n.closeFailureTabletRefused,
  CloseFailure.accountDisabled => l10n.serviceFailureAccountDisabled,
  CloseFailure.refused => l10n.closeFailureRefused,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  CloseFailure.unexpected || null => l10n.closeUncertainText,
};

Widget _odometer(
  BuildContext context,
  CloseState state,
  CloseController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final int? reference = state.referenceKm;
  final bool hasError = state.failure != null;
  return scaffold(
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(header: true, child: Text(l10n.serviceCloseOdometerTitle, style: text.headlineLarge)),
        const SizedBox(height: FidjuSpacing.xs),
        Text(
          reference == null
              ? l10n.serviceOdometerLastUnknown
              : l10n.serviceOdometerLast(formatKmWithUnit(reference)),
          style: text.bodyLarge!.copyWith(color: FidjuColors.gray600),
        ),
        const SizedBox(height: FidjuSpacing.md),
        OdometerDisplay(km: state.odometerKm, hasError: hasError),
        if (hasError) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          StatusBanner(message: closeFailureText(l10n, state), variant: StatusBannerVariant.error),
        ],
        const SizedBox(height: FidjuSpacing.lg),
        OdometerKeypad(onDigit: controller.typeDigit, onErase: controller.eraseDigit),
      ],
    ),
    actions: <Widget>[
      ServiceButton(label: l10n.serviceOdometerValidate, onPressed: controller.validateOdometer),
      ServiceButton(
        label: l10n.serviceCloseBackToService,
        kind: ServiceButtonKind.secondary,
        onPressed: controller.cancel,
      ),
    ],
  );
}

Widget _warning(
  BuildContext context,
  CloseState state,
  CloseController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final int last = state.referenceKm ?? 0;
  final int entered = state.odometerKm ?? 0;
  Widget line(String label, String value, {bool highlight = false}) => Container(
    margin: const EdgeInsets.only(bottom: FidjuSpacing.sm),
    padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.md),
    decoration: BoxDecoration(
      color: highlight ? FidjuColors.yellowLight : FidjuColors.gray50,
      borderRadius: BorderRadius.circular(FidjuRadii.card),
      border: Border.all(color: highlight ? FidjuColors.yellow : FidjuColors.gray200, width: 2),
    ),
    child: Row(
      children: <Widget>[
        Expanded(
          child: Text(
            label,
            style: text.labelMedium!.copyWith(color: highlight ? FidjuColors.black : FidjuColors.gray600),
          ),
        ),
        const SizedBox(width: FidjuSpacing.sm),
        Text(value, style: text.titleLarge!.copyWith(fontWeight: FontWeight.w800)),
      ],
    ),
  );
  return scaffold(
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        const ServiceRoundIcon(icon: Icons.info_outline),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          child: Text(l10n.serviceWarningTitle, textAlign: TextAlign.center, style: text.headlineLarge),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        line(l10n.serviceWarningLast, formatKmWithUnit(last)),
        line(l10n.serviceWarningEntered, formatKmWithUnit(entered)),
        line(l10n.serviceWarningGap, l10n.serviceWarningGapKm(formatKmWithUnit(entered - last)), highlight: true),
        const SizedBox(height: FidjuSpacing.sm),
        Text(l10n.serviceWarningText, style: text.bodyLarge),
      ],
    ),
    // « Corriger » est le geste principal : une faute de frappe est le cas le plus
    // probable ; confirmer reste un geste volontaire (maquette, ADR 0060).
    actions: <Widget>[
      ServiceButton(label: l10n.serviceWarningFix, onPressed: controller.correctOdometer),
      ServiceButton(
        label: l10n.serviceWarningConfirm,
        kind: ServiceButtonKind.secondary,
        onPressed: controller.confirmHighOdometer,
      ),
    ],
  );
}

/// Refus de la fermeture : le service reste ouvert et le chauffeur reste connecté.
/// « Encaisser en espèces » (refus `WAVE_PAYMENT_PENDING`) n'est pas proposé : l'écran
/// d'encaissement n'existe pas encore dans l'app (L1-PAY-01).
Widget _refused(
  BuildContext context,
  CloseState state,
  CloseController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final bool ride = state.failure == CloseFailure.rideInProgress;
  final bool wave = state.failure == CloseFailure.wavePaymentPending;
  final String title = state.refusedOnReplay
      ? l10n.closeRefusedReplayTitle
      : ride
      ? l10n.closeRefusedRideTitle
      : l10n.closeRefusedTitle;
  final String reason = closeFailureText(l10n, state);
  return scaffold(
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ServiceNotice(
          icon: ride || wave ? Icons.info_outline : Icons.error_outline,
          iconColor: ride || wave ? FidjuColors.black : FidjuColors.red,
          title: title,
          text: state.refusedOnReplay ? l10n.closeRefusedReplayText : reason,
          extra: wave ? l10n.closeRefusedWaveHint : null,
          traceId: state.traceId,
        ),
        if (state.refusedOnReplay) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          Text(reason, textAlign: TextAlign.center, style: text.bodyLarge),
        ],
        const SizedBox(height: FidjuSpacing.lg),
        ReasonLine(done: true, text: l10n.closeRefusedStaysOpen),
      ],
    ),
    actions: <Widget>[
      ServiceButton(
        label: ride ? l10n.closeRefusedRideBack : l10n.serviceCloseBackToService,
        onPressed: controller.cancel,
      ),
    ],
  );
}

/// Service fermé par le cœur : récapitulatif, remise de caisse créée par le
/// système (le chauffeur ne saisit aucun montant) et fin de session.
Widget _closed(
  BuildContext context,
  WidgetRef ref,
  CloseState state,
  CloseController controller,
  _ScaffoldBuilder scaffold,
) {
  final AppLocalizations l10n = AppLocalizations.of(context);
  final TextTheme text = FidjuTypography.of(context);
  final ShiftSummary summary = state.summary!;
  final bool signingOut = state.phase == ClosePhase.signingOut;
  final DateTime endedAt = summary.endedAt ?? ref.read(serviceClockProvider)();
  final int? startKm = summary.startOdometerKm ?? state.shift?.startOdometerKm;
  final int? endKm = summary.endOdometerKm ?? state.odometerKm;
  final String? reference = summary.cashHandoverId == null
      ? null
      : summary.cashHandoverId!.length > 8
      ? summary.cashHandoverId!.substring(0, 8).toUpperCase()
      : summary.cashHandoverId!.toUpperCase();
  return scaffold(
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        const ServiceRoundIcon(
          icon: Icons.check_circle_outline,
          color: FidjuColors.green,
          background: FidjuColors.greenLight,
          border: FidjuColors.green,
        ),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          liveRegion: true,
          child: Text(
            l10n.closeDoneTitle(DakarTime.formatTime(endedAt)),
            textAlign: TextAlign.center,
            style: text.headlineLarge,
          ),
        ),
        const SizedBox(height: FidjuSpacing.sm),
        Text(l10n.closeDoneHandover, textAlign: TextAlign.center, style: text.bodyLarge),
        if (reference != null)
          Text(
            l10n.closeDoneReference(reference),
            textAlign: TextAlign.center,
            style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
          ),
        const SizedBox(height: FidjuSpacing.lg),
        Semantics(
          header: true,
          child: Text(l10n.closeRecapTitle, style: text.titleLarge),
        ),
        const SizedBox(height: FidjuSpacing.sm),
        _RecapLine(
          label: l10n.closeRecapHours,
          value: l10n.closeRecapHoursValue(
            DakarTime.formatTime(summary.startedAt),
            DakarTime.formatTime(endedAt),
          ),
        ),
        if (startKm != null && endKm != null)
          _RecapLine(
            label: l10n.closeRecapOdometer,
            value: l10n.closeRecapOdometerValue(formatKm(startKm), formatKmWithUnit(endKm)),
          ),
        _RecapLine(label: l10n.closeRecapRides, value: '${summary.rideCount}'),
        _RecapLine(label: l10n.closeRecapHelee, value: '${summary.heleeRideCount}'),
        _RecapLine(label: l10n.closeRecapCash, value: formatFcfa(summary.cashCollectedXof)),
        _RecapLine(label: l10n.closeRecapMobile, value: formatFcfa(summary.mobileMoneyCollectedXof)),
        _RecapLine(
          label: l10n.closeRecapUnpaid,
          value: '${summary.unpaidRideCount}',
          attention: summary.unpaidRideCount > 0,
        ),
        const SizedBox(height: FidjuSpacing.sm),
        Container(
          padding: const EdgeInsets.all(FidjuSpacing.lg),
          decoration: BoxDecoration(
            color: FidjuColors.yellowLight,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
            border: Border.all(color: FidjuColors.yellow, width: 2),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Text(l10n.closeDoneCashLabel, style: text.labelMedium),
              Text(
                formatFcfa(summary.cashCollectedXof),
                style: text.displayLarge!.copyWith(fontWeight: FontWeight.w800),
              ),
              Text(l10n.closeDoneCashHint, style: text.bodyMedium),
            ],
          ),
        ),
        const SizedBox(height: FidjuSpacing.md),
        Text(
          summary.unpaidRideCount > 0 ? l10n.closeRecapUnpaidNote : l10n.closeRecapHandoverAuto,
          style: text.bodyMedium,
        ),
      ],
    ),
    actions: <Widget>[
      if (state.signOutFailed)
        ReasonLine(text: l10n.closeSignOutFailed)
      else
        ReasonLine(text: signingOut ? l10n.closeSigningOut : l10n.closeSignOutHint),
      ServiceButton(
        label: l10n.closeFinish,
        busy: signingOut,
        onPressed: signingOut ? null : controller.finish,
      ),
    ],
  );
}

/// Ligne du récapitulatif : étiquette à gauche, valeur à droite.
class _RecapLine extends StatelessWidget {
  const _RecapLine({required this.label, required this.value, this.attention = false});

  final String label;
  final String value;

  /// Mise en évidence (courses non payées).
  final bool attention;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Container(
      margin: const EdgeInsets.only(bottom: FidjuSpacing.xs),
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.smPlus),
      decoration: BoxDecoration(
        color: attention ? FidjuColors.yellowLight : FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: attention ? FidjuColors.yellow : FidjuColors.gray200, width: 2),
      ),
      child: Row(
        children: <Widget>[
          Expanded(child: Text(label, style: text.labelMedium!.copyWith(color: FidjuColors.black))),
          const SizedBox(width: FidjuSpacing.sm),
          Flexible(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: text.titleLarge!.copyWith(fontWeight: FontWeight.w800),
            ),
          ),
        ],
      ),
    );
  }
}
