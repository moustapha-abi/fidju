import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../offer/offer_models.dart' show OfferPaymentMethod;
import '../payment/cash_controller.dart';
import '../payment/cash_payment_screen.dart';
import '../payment/cash_state.dart';
import '../queue/queue_screen.dart';
import '../ride/ride_models.dart';
import 'close_controller.dart';
import 'close_gateway.dart';
import 'close_state.dart';
import 'service_format.dart';
import 'shift_models.dart';
import 'widgets/hourglass_icon.dart';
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
      banner: offlineBanner
          ? OfflineStrip(
              message: l10n.serviceOfflineBanner,
              onSee: () => unawaited(openQueueScreen(context)),
              seeLabel: l10n.queueSee,
              seeSemanticLabel: l10n.queueSeeSemantics,
            )
          : null,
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
        // « Revenir au service » est le geste principal : la fermeture reste dans la
        // file du téléphone, rien n'est annulé. « Actualiser » relit le service.
        // Sans service lu (attente reprise hors réseau), le retour n'est pas proposé :
        // l'accueil ne saurait pas dire que le service est ouvert.
        actions: <Widget>[
          if (state.shift != null)
            ServiceButton(label: l10n.serviceCloseBackToService, onPressed: controller.backToService),
          ServiceButton(
            label: l10n.serviceRefresh,
            kind: ServiceButtonKind.secondary,
            onPressed: controller.reload,
          ),
        ],
      ),
      ClosePhase.expired => scaffold(
        body: ServiceNotice(
          // Rien n'est perdu et le service est ouvert : le rouge est réservé aux alertes.
          icon: Icons.info_outline,
          iconColor: FidjuColors.black,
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
      // Le récapitulatif est affiché par `ClosedRecapOverlay`, au-dessus de l'app : il
      // reste visible après la fin de session.
      ClosePhase.closed => const SizedBox.shrink(),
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
  CloseFailure.odometerInvalid when state.refusalBoundIsLastReading => l10n.closeFailureOdometerInvalidLast(
    formatKmWithUnit(state.refusalBoundKm ?? 0),
  ),
  CloseFailure.odometerInvalid => l10n.closeFailureOdometerInvalid(
    formatKmWithUnit(state.refusalBoundKm ?? 0),
  ),
  CloseFailure.rideInProgress => l10n.closeFailureRideInProgress,
  CloseFailure.wavePaymentPending => l10n.closeFailureWavePaymentPending,
  CloseFailure.shiftNotFound => l10n.closeFailureShiftNotFound,
  CloseFailure.sessionRequired => l10n.closeFailureSessionRequired,
  CloseFailure.tabletRefused => l10n.closeFailureTabletRefused,
  CloseFailure.accountDisabled => l10n.serviceFailureAccountDisabled,
  CloseFailure.refused => l10n.closeFailureRefused,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ». Le service déjà
  // fermé n'est jamais montré comme un refus (le contrôleur relit le service) ; sans lecture, c'est
  // l'état incertain.
  CloseFailure.unexpected || CloseFailure.shiftAlreadyClosed || null => l10n.closeUncertainText,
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
        // Avec le message d'erreur, l'en-tête se resserre : titre et rappel du relevé de
        // début tiennent chacun sur une ligne (ils rétrécissent plutôt que de passer à
        // la ligne), le chiffre saisi et le message prennent moins de place.
        Semantics(
          header: true,
          child: hasError
              ? FittedBox(
                  fit: BoxFit.scaleDown,
                  alignment: Alignment.centerLeft,
                  child: Text(l10n.serviceCloseOdometerTitle, softWrap: false, style: text.headlineLarge),
                )
              : Text(l10n.serviceCloseOdometerTitle, style: text.headlineLarge),
        ),
        // Avec le message d'erreur, le rappel du relevé de référence est masqué : le
        // message donne déjà la même valeur, et sa place sert au pavé (sans défilement).
        if (hasError)
          const SizedBox(height: FidjuSpacing.xs)
        else ...<Widget>[
          const SizedBox(height: FidjuSpacing.xs),
          _OdometerStartLine(
            text: reference == null
                ? l10n.closeOdometerStartUnknown
                : state.referenceIsLastReading
                ? l10n.closeOdometerLast(formatKmWithUnit(reference))
                : l10n.closeOdometerStart(formatKmWithUnit(reference)),
            compact: false,
          ),
          const SizedBox(height: FidjuSpacing.md),
        ],
        OdometerDisplay(km: state.odometerKm, hasError: hasError, compact: hasError),
        if (hasError) ...<Widget>[
          const SizedBox(height: FidjuSpacing.xs),
          _OdometerError(message: closeFailureText(l10n, state)),
        ],
        SizedBox(height: hasError ? FidjuSpacing.xs : FidjuSpacing.lg),
        // Avec le message d'erreur, les touches passent à 56 dp : le pavé et les deux
        // boutons tiennent sans défiler sur un écran de 800 dp (charte, pavé de relevé).
        OdometerKeypad(onDigit: controller.typeDigit, onErase: controller.eraseDigit, compact: hasError),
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

/// Rappel du relevé de début sous le titre ; sur une seule ligne qui rétrécit
/// quand le message d'erreur a besoin de la place.
class _OdometerStartLine extends StatelessWidget {
  const _OdometerStartLine({required this.text, required this.compact});

  final String text;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final TextStyle style = FidjuTypography.of(context).bodyLarge!.copyWith(color: FidjuColors.gray600);
    if (!compact) return Text(text, style: style);
    return FittedBox(
      fit: BoxFit.scaleDown,
      alignment: Alignment.centerLeft,
      child: Text(text, softWrap: false, style: style),
    );
  }
}

/// Message d'erreur du relevé : bandeau rouge clair resserré (13 px, marges de 6 dp
/// en hauteur), sur toute la largeur, sans icône : la place sert aux deux phrases
/// (la règle et la valeur de référence, puis l'issue « prévenez le gestionnaire »)
/// pour que le pavé tienne sans défiler. La couleur n'est jamais seule : le texte
/// dit l'erreur.
class _OdometerError extends StatelessWidget {
  const _OdometerError({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Container(
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.md, vertical: 6),
      decoration: BoxDecoration(
        color: FidjuColors.redLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Text(
        message,
        style: FidjuTypography.of(context).bodyMedium!.copyWith(color: FidjuColors.red, fontSize: 13),
      ),
    ),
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

/// Ouvre l'encaissement en espèces de la course [pending] désignée par le refus
/// `WAVE_PAYMENT_PENDING` (contrat `closeShift`, `pendingWaveRides`).
///
/// L'écran d'encaissement relit la course par `getRide` (rôle `DRIVER`) à son ouverture ;
/// il n'a besoin ici que de l'identifiant et du montant dû, que le refus donne : la
/// course passée est donc le modèle minimal (`TERMINEE`, mode Wave, montant dû de
/// `PendingWaveRide`), sans aucune donnée du passager. Hors réseau, c'est ce modèle qui
/// permet le geste, mis en file comme tout encaissement.
///
/// Au retour (« Je suis disponible », ou retour du système après un encaissement réussi
/// ou une course déjà payée), le chauffeur retrouve le service ouvert : la fermeture n'est
/// jamais relancée d'elle-même, il la relance quand il le veut.
void _openWaveCash(BuildContext context, PendingWaveRide pending) {
  final ProviderContainer container = ProviderScope.containerOf(context);
  final CloseController controller = container.read(closeControllerProvider.notifier);
  final DriverRide ride = DriverRide(
    id: pending.rideId,
    status: RideStatus.completed,
    amountDueXof: pending.amountDueXof,
    paymentMethod: OfferPaymentMethod.wave,
    mobilePaymentDeadlineAt: pending.mobilePaymentDeadlineAt,
  );
  unawaited(
    Navigator.of(context)
        .push<void>(
          MaterialPageRoute<void>(
            builder: (BuildContext routeContext) => CashPaymentScreen(
              ride: ride,
              followPayment: true,
              onAvailable: () {
                Navigator.of(routeContext).pop();
                controller.cancel();
              },
            ),
          ),
        )
        .then((_) {
          // Retour du système après un encaissement enregistré : le refus ne vaut plus.
          final CashState cash = container.read(cashControllerProvider);
          if (cash.phase == CashPhase.paid && cash.ride?.id == pending.rideId) controller.cancel();
        }),
  );
}

/// Refus de la fermeture : le service reste ouvert et le chauffeur reste connecté.
///
/// `WAVE_PAYMENT_PENDING` : quand le cœur désigne EXACTEMENT UNE course
/// (`CloseState.cashableWaveRide`), « Encaisser en espèces » est le geste clé et ouvre
/// l'encaissement de cette course. Avec PLUSIEURS courses en attente, ou sans liste
/// lisible, aucun encaissement n'est proposé et la consigne reste celle d'avant : ce qui
/// identifie chaque course à l'écran est une question ouverte (issue #583, PR #527), que
/// ce code ne tranche pas.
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
  final PendingWaveRide? cashable = state.cashableWaveRide;
  // Ordre : la cause, la consigne (graisse normale), l'issue en vert, puis la
  // référence pour le support en petit, tout en bas.
  final String? traceId = state.traceId;
  return scaffold(
    body: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        ServiceNotice(
          // Prototype (`c_fin_wave`) : le sablier « attente » pour le paiement Wave en
          // attente, l'information pour une course en cours, l'erreur pour le reste.
          icon: wave ? null : (ride ? Icons.info_outline : Icons.error_outline),
          glyph: wave ? const HourglassIcon() : null,
          iconColor: ride || wave ? FidjuColors.black : FidjuColors.red,
          title: title,
          text: state.refusedOnReplay ? l10n.closeRefusedReplayText : reason,
        ),
        if (state.refusedOnReplay) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          Text(reason, textAlign: TextAlign.center, style: text.bodyLarge),
        ],
        if (wave) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          Text(
            cashable == null ? l10n.closeRefusedWaveHint : l10n.closeRefusedWaveHintOne,
            textAlign: TextAlign.center,
            style: text.bodyLarge,
          ),
        ],
        const SizedBox(height: FidjuSpacing.lg),
        ReasonLine(done: true, text: l10n.closeRefusedStaysOpen),
        if (traceId != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.lg),
          Text(
            l10n.serviceTrace(traceId),
            textAlign: TextAlign.center,
            style: text.bodySmall!.copyWith(color: FidjuColors.gray600),
          ),
        ],
      ],
    ),
    actions: <Widget>[
      if (wave && cashable != null)
        ServiceButton(
          label: l10n.closeRefusedWaveCash,
          icon: Icons.payments_outlined,
          keyGesture: true,
          onPressed: () => _openWaveCash(context, cashable),
        ),
      ServiceButton(
        label: ride ? l10n.closeRefusedRideBack : l10n.serviceCloseBackToService,
        kind: wave && cashable != null ? ServiceButtonKind.secondary : ServiceButtonKind.primary,
        onPressed: controller.cancel,
      ),
    ],
  );
}
