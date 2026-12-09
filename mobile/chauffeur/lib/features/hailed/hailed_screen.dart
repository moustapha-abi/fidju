import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../alert/widgets/alert_entry_button.dart';
import '../offer/offer_format.dart';
import '../offer/offer_models.dart' show OfferPaymentMethod;
import '../queue/queue_screen.dart';
import '../ride/ride_controller.dart';
import '../ride/ride_models.dart';
import '../ride/ride_screen.dart';
import '../ride/ride_state.dart';
import '../ride/widgets/offline_strip.dart';
import '../ride/widgets/ride_button.dart';
import '../ride/widgets/ride_scaffold.dart';
import 'hailed_controller.dart';
import 'hailed_models.dart';
import 'hailed_state.dart';
import 'widgets/hailed_parts.dart';

/// Parcours de la course hélée de l'app chauffeur (L1-RID-03, partie mobile 1) :
/// lecture de la position, création de la course, écran « En course · hélée »,
/// destination facultative, puis fin de course par l'écran « Course terminée » du
/// parcours de la course (`RideScreen`).
///
/// Ne fait aucun appel réseau : tout passe par [HailedController]. L'écran
/// « Disponible » le montre dès que la course hélée n'est plus au repos. Ni carte,
/// ni alerte : parties suivantes.
class HailedView extends ConsumerWidget {
  const HailedView({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final HailedState state = ref.watch(hailedControllerProvider);
    final HailedController controller = ref.read(hailedControllerProvider.notifier);
    final AppLocalizations l10n = AppLocalizations.of(context);

    Widget scaffold({required Widget body, List<Widget> actions = const <Widget>[]}) => RideScaffold(
      banner: state.offline
          ? RideOfflineStrip(
              message: l10n.rideOfflineBanner,
              onSee: () => unawaited(openQueueScreen(context, fromRide: true)),
              seeLabel: l10n.queueSee,
              seeSemanticLabel: l10n.queueSeeSemantics,
            )
          : null,
      body: body,
      actions: actions,
    );

    switch (state.phase) {
      // Jamais rendu : l'écran « Disponible » ne délègue qu'une fois la course commencée.
      case HailedPhase.idle:
        return const SizedBox.shrink();
      case HailedPhase.locating:
        return scaffold(
          body: Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
            child: Center(child: HailedBusy(message: l10n.hailedLocating)),
          ),
        );
      case HailedPhase.creating:
        return scaffold(
          body: Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
            child: Center(child: HailedBusy(message: l10n.hailedCreating)),
          ),
        );
      case HailedPhase.positionFailed:
        // Choix A2 : aucune consigne vers les réglages, le gestionnaire de flotte gère
        // l'autorisation et la localisation. « Position introuvable » ne concerne que les
        // lectures qui échouent sans cause d'autorisation.
        final HailedPositionFailure? failure = state.positionFailure;
        final bool managerCause =
            failure == HailedPositionFailure.denied || failure == HailedPositionFailure.serviceDisabled;
        return scaffold(
          body: HailedNotice(
            icon: Icons.location_off_outlined,
            title: switch (failure) {
              HailedPositionFailure.denied => l10n.positionDeniedTitle,
              HailedPositionFailure.serviceDisabled => l10n.positionOffTitle,
              _ => l10n.hailedPositionTitle,
            },
            text: switch (failure) {
              HailedPositionFailure.denied => l10n.hailedPositionDenied,
              HailedPositionFailure.serviceDisabled => l10n.hailedPositionServiceDisabled,
              HailedPositionFailure.timeout => l10n.hailedPositionTimeout,
              HailedPositionFailure.unavailable || null => l10n.hailedPositionUnavailable,
            },
            extra: managerCause ? l10n.positionManagerHint : null,
          ),
          actions: <Widget>[
            RideButton(label: l10n.hailedRetry, onPressed: () => unawaited(controller.retry())),
            HailedOutlineButton(label: l10n.hailedBackToService, onPressed: controller.leave),
          ],
        );
      case HailedPhase.queued:
        // Rien n'est confirmé : la pastille ne dit pas « En course », le texte dit que la
        // course est seulement gardée sur le téléphone.
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              HailedPill(label: l10n.hailedStatusQueued),
              const SizedBox(height: FidjuSpacing.lg),
              HailedNotice(
                icon: Icons.schedule,
                title: l10n.hailedQueuedTitle,
                text: l10n.hailedQueuedText,
                extra: l10n.hailedQueuedFinish,
              ),
            ],
          ),
          // Inactif tant que le cœur n'a pas donné l'identifiant de la course.
          actions: <Widget>[
            RideButton(
              label: l10n.rideComplete,
              icon: Icons.flag_outlined,
              keyGesture: true,
              onPressed: null,
            ),
          ],
        );
      case HailedPhase.uncertain:
        return scaffold(
          body: HailedNotice(
            icon: Icons.help_outline,
            title: l10n.hailedUncertainTitle,
            text: l10n.hailedUncertainText,
          ),
          actions: <Widget>[
            RideButton(label: l10n.hailedBackToService, onPressed: controller.leave),
          ],
        );
      case HailedPhase.notSent:
        return scaffold(
          body: HailedNotice(
            icon: Icons.cloud_off_outlined,
            title: l10n.hailedNotSentTitle,
            text: l10n.hailedNotSentText,
          ),
          actions: <Widget>[
            RideButton(label: l10n.hailedBackToService, onPressed: controller.leave),
          ],
        );
      case HailedPhase.refused:
        return scaffold(
          body: HailedNotice(
            icon: Icons.error_outline,
            title: l10n.hailedRefusedTitle,
            text: hailedFailureText(l10n, state.failure),
            traceId: state.traceId,
          ),
          actions: <Widget>[
            RideButton(label: l10n.hailedBackToService, onPressed: controller.leave),
          ],
        );
      case HailedPhase.active:
        final DriverRide? ride = state.ride;
        if (ride == null) return scaffold(body: const SizedBox.shrink());
        bool dropoffRequired = false;
        if (state.finishing) {
          final RideState rides = ref.watch(rideControllerProvider);
          // Le cœur refuse de terminer sans destination : refus rendu tel quel, la
          // destination peut être ajoutée puis la fin de course refaite.
          dropoffRequired =
              rides.phase == RidePhase.refused && rides.failure == RideFailure.dropoffRequired;
          if (!dropoffRequired) {
            return RideScreen(
              rideId: ride.id,
              alreadyOpen: true,
              hailed: true,
              onAvailable: controller.leave,
            );
          }
        }
        return _active(context, state, ride, controller, scaffold, dropoffRequired);
    }
  }

  Widget _active(
    BuildContext context,
    HailedState state,
    DriverRide ride,
    HailedController controller,
    Widget Function({required Widget body, List<Widget> actions}) scaffold,
    bool dropoffRequired,
  ) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme theme = FidjuTypography.of(context);
    final HailedPill pill = HailedPill(label: l10n.hailedStatusActive);
    switch (state.dropoffStep) {
      case DropoffStep.loading:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              Padding(
                padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
                child: Center(child: HailedBusy(message: l10n.hailedLandmarksLoading)),
              ),
            ],
          ),
        );
      case DropoffStep.sending:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              Padding(
                padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.xxxl),
                child: Center(child: HailedBusy(message: l10n.hailedDropoffSending)),
              ),
            ],
          ),
        );
      case DropoffStep.loadFailed:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.lg),
              HailedNotice(
                icon: Icons.error_outline,
                title: l10n.hailedLandmarksFailedTitle,
                text: dropoffFailureText(l10n, state.dropoffFailure, reading: true),
                traceId: state.dropoffTraceId,
              ),
            ],
          ),
          actions: <Widget>[
            RideButton(
              label: l10n.hailedRetry,
              onPressed: () => unawaited(controller.openDropoff()),
            ),
            HailedOutlineButton(label: l10n.hailedDropoffLater, onPressed: controller.closeDropoff),
          ],
        );
      case DropoffStep.choosing:
        return scaffold(
          body: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              pill,
              const SizedBox(height: FidjuSpacing.lg),
              Semantics(
                header: true,
                child: Text(
                  l10n.hailedDropoffPickerTitle,
                  style: theme.headlineLarge!.copyWith(color: FidjuColors.white),
                ),
              ),
              const SizedBox(height: FidjuSpacing.xs),
              Text(
                l10n.hailedDropoffPickerHint,
                style: theme.bodyLarge!.copyWith(color: FidjuColors.gray200),
              ),
              const SizedBox(height: FidjuSpacing.lg),
              if (state.landmarks.isEmpty)
                Text(
                  l10n.hailedLandmarksEmpty,
                  style: theme.bodyLarge!.copyWith(color: FidjuColors.white),
                ),
              for (final Landmark landmark in state.landmarks) ...<Widget>[
                HailedLandmarkRow(
                  name: landmark.name,
                  neighborhood: landmark.neighborhood,
                  semanticLabel: l10n.hailedLandmarkChoose(landmark.name),
                  onPressed: () => unawaited(controller.chooseDropoff(landmark)),
                ),
                const SizedBox(height: FidjuSpacing.sm),
              ],
            ],
          ),
          actions: <Widget>[
            HailedOutlineButton(label: l10n.hailedDropoffLater, onPressed: controller.closeDropoff),
          ],
        );
      case DropoffStep.none:
      case DropoffStep.queued:
      case DropoffStep.refused:
        break;
    }

    final bool queuedDropoff = state.dropoffStep == DropoffStep.queued;
    final String? dropoffLabel = ride.dropoffLabel ?? (queuedDropoff ? state.chosen?.name : null);
    final DateTime? startedAt = state.startedAt;
    final bool showStatusMessage =
        dropoffRequired || queuedDropoff || state.dropoffStep == DropoffStep.refused;
    return scaffold(
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          pill,
          const SizedBox(height: FidjuSpacing.lg),
          // Masquée quand un message d'état occupe la place : le geste et le montant
          // restent visibles sans défiler.
          if (startedAt != null && !showStatusMessage) ...<Widget>[
            HailedMessage(ok: true, text: l10n.hailedStarted(DakarTime.formatTime(startedAt))),
            const SizedBox(height: FidjuSpacing.md),
          ],
          if (state.dropoffStep == DropoffStep.refused) ...<Widget>[
            HailedMessage(
              title: l10n.hailedDropoffRefusedTitle,
              text: dropoffFailureText(l10n, state.dropoffFailure, reading: false),
            ),
            if (state.dropoffTraceId != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.sm),
              Text(
                l10n.rideTrace(state.dropoffTraceId!),
                style: theme.bodySmall!.copyWith(color: FidjuColors.gray200),
              ),
            ],
            const SizedBox(height: FidjuSpacing.md),
          ],
          if (dropoffRequired) ...<Widget>[
            HailedMessage(text: l10n.hailedDropoffRequired),
            const SizedBox(height: FidjuSpacing.md),
          ],
          HailedValueCard(title: l10n.hailedPickupTitle, value: l10n.hailedPickupValue),
          if (dropoffLabel != null) ...<Widget>[
            const SizedBox(height: FidjuSpacing.md),
            HailedValueCard(
              title: l10n.hailedDropoffTitle,
              value: dropoffLabel,
              caption: queuedDropoff ? l10n.hailedDropoffQueuedNote : null,
            ),
          ],
          const SizedBox(height: FidjuSpacing.md),
          _Tiles(ride: ride),
        ],
      ),
      actions: <Widget>[
        RideButton(
          label: l10n.rideComplete,
          icon: Icons.flag_outlined,
          keyGesture: true,
          onPressed: () => unawaited(controller.finish()),
        ),
        if (dropoffLabel == null)
          HailedOutlineButton(
            label: l10n.hailedAddDropoff,
            icon: Icons.add,
            onPressed: () => unawaited(controller.openDropoff()),
          ),
        // La course hélée est `EN_COURSE` : « Alerte » reste le dernier bouton.
        if (ride.status == RideStatus.inProgress) AlertEntryButton(rideId: ride.id, hailed: true),
      ],
    );
  }
}

/// Texte d'un refus ou d'un échec de la course hélée, d'après le fichier de
/// traduction.
String hailedFailureText(AppLocalizations l10n, HailedFailure? failure) => switch (failure) {
  HailedFailure.noOpenShift => l10n.hailedFailureNoOpenShift,
  HailedFailure.rideInProgress => l10n.hailedFailureRideInProgress,
  HailedFailure.forbidden => l10n.hailedFailureForbidden,
  HailedFailure.sessionRequired => l10n.hailedFailureSessionRequired,
  HailedFailure.outsideServiceArea => l10n.hailedFailureOutsideServiceArea,
  HailedFailure.dropoffNotEditable => l10n.hailedFailureDropoffNotEditable,
  HailedFailure.notFound => l10n.hailedFailureNotFound,
  HailedFailure.refused => l10n.hailedFailureRefused,
  HailedFailure.network => l10n.hailedFailureNetwork,
  HailedFailure.dropoffNotSent => l10n.hailedFailureDropoffNotSent,
  // Hors d'un refus du cœur, l'état est incertain : on n'affirme pas « refusé ».
  HailedFailure.unexpected || null => l10n.hailedFailureUnexpected,
};

/// Texte d'un échec de la destination, propre à son contexte : la course est déjà
/// démarrée. [reading] : lecture des repères (rien n'a été envoyé) ; sinon,
/// enregistrement de la destination.
String dropoffFailureText(AppLocalizations l10n, HailedFailure? failure, {required bool reading}) =>
    switch (failure) {
      HailedFailure.forbidden => l10n.hailedFailureDropoffForbidden,
      HailedFailure.network => l10n.hailedFailureNetwork,
      HailedFailure.unexpected || HailedFailure.refused || null when reading =>
        l10n.hailedFailureLandmarksUnexpected,
      _ => hailedFailureText(l10n, failure),
    };

/// Montant dû et mode de paiement, tels que le cœur les a rendus (jamais calculés
/// ici) ; les deux cartes s'empilent quand le texte est agrandi.
class _Tiles extends StatelessWidget {
  const _Tiles({required this.ride});

  final DriverRide ride;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final int? amount = ride.amountDueXof;
    final String? payment = switch (ride.paymentMethod) {
      OfferPaymentMethod.wave => l10n.offerPaymentWave,
      OfferPaymentMethod.orangeMoney => l10n.offerPaymentOrangeMoney,
      OfferPaymentMethod.cash => l10n.offerPaymentCash,
      null => null,
    };
    if (amount == null && payment == null) return const SizedBox.shrink();
    final bool stacked = MediaQuery.textScalerOf(context).scale(1) > 1.15;
    final Widget? amountTile = amount == null
        ? null
        : HailedTile(
            label: l10n.offerAmountLabel,
            value: l10n.offerAmountValue(formatXof(amount)),
            caption: l10n.hailedPriceFixed,
          );
    final Widget? paymentTile = payment == null
        ? null
        : HailedTile(
            label: l10n.offerPaymentLabel,
            value: payment,
            caption: l10n.offerPaymentAfterRide,
          );
    if (stacked) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          ?amountTile,
          if (amountTile != null && paymentTile != null) const SizedBox(height: FidjuSpacing.md),
          ?paymentTile,
        ],
      );
    }
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        if (amountTile != null) Expanded(child: amountTile),
        if (amountTile != null && paymentTile != null) const SizedBox(width: FidjuSpacing.md),
        if (paymentTile != null) Expanded(child: paymentTile),
      ],
    );
  }
}
