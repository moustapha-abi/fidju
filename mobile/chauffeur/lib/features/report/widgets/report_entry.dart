import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../offer/offer_controller.dart';
import '../../offer/offer_state.dart';
import '../../offer/widgets/offer_outcome_notice.dart';
import '../../ride/ride_controller.dart';
import '../../ride/ride_models.dart';
import '../../ride/widgets/ride_button.dart';
import '../report_controller.dart';
import '../report_screen.dart';
import '../report_state.dart';

/// Porte d'entrée « Signaler le passager » de l'écran « Course payée » (L1-SAF-02,
/// proposition 58 du design) : bouton secondaire de 64 dp, à contour blanc, posé SOUS « Je
/// suis disponible », qui reste le geste principal. Elle n'envoie rien : elle ouvre l'écran
/// de saisie.
///
/// Une fois un signalement enregistré pour cette course, la porte disparaît et laisse place
/// au message « Signalement enregistré. FIDJU l'a reçu. ». À poser seulement pour une course
/// `PAYEE` qui n'est pas une course hélée (aucun passager de l'app), et jamais pour un
/// encaissement seulement « en file ».
class ReportPaidEntry extends ConsumerWidget {
  const ReportPaidEntry({super.key, required this.rideId, this.pickupLabel});

  final String rideId;

  /// Lieu de prise en charge rappelé sur l'écran de saisie ; `null` s'il n'est pas connu.
  final String? pickupLabel;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    if (ref.watch(reportedRidesProvider).contains(rideId)) {
      return OfferOutcomeNotice(text: l10n.reportDone, icon: Icons.check_circle_outline);
    }
    return RideButton(
      label: l10n.reportEntry,
      secondary: true,
      onPressed: () => unawaited(
        openReportScreen(
          context,
          rideId: rideId,
          origin: ReportOrigin.paid,
          pickupLabel: pickupLabel,
        ),
      ),
    );
  }
}

/// Porte d'entrée « Signaler le passager » de l'écran « Disponible » après l'annulation de
/// la course par le chauffeur : bouton à contour blanc de 48 dp sous le message « Course
/// annulée… », au-dessus de « Course hélée » qui garde ses 96 dp.
///
/// Elle n'existe que tant que ce message est à l'écran (phase `rideCancelled` du parcours
/// des propositions, avec la course annulée) et disparaît dès qu'un signalement est
/// enregistré : le message devient alors « Signalement enregistré. FIDJU l'a reçu. ».
class ReportCancelledEntry extends ConsumerWidget {
  const ReportCancelledEntry({super.key});

  /// Hauteur de la porte d'entrée de « Disponible » (maquette : 48 dp).
  static const double height = 48;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final OfferState offer = ref.watch(offerControllerProvider);
    final String? rideId = offer.rideId;
    if (offer.phase != OfferPhase.rideCancelled || rideId == null) {
      return const SizedBox.shrink();
    }
    if (ref.watch(reportedRidesProvider).contains(rideId)) return const SizedBox.shrink();
    // La course annulée doit être connue et d'une origine autre que `HELEE` : sinon, pas de porte.
    final DriverRide? cancelled = ref.watch(rideControllerProvider).ride;
    if (cancelled == null || cancelled.id != rideId || !cancelled.passengerReportable) {
      return const SizedBox.shrink();
    }
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextStyle textStyle = FidjuTypography.of(
      context,
    ).labelLarge!.copyWith(color: FidjuColors.white);
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
      child: TextButton(
        onPressed: () {
          // Le repère de prise en charge est celui de la course annulée, s'il est encore lu.
          final DriverRide? ride = ref.read(rideControllerProvider).ride;
          unawaited(
            openReportScreen(
              context,
              rideId: rideId,
              origin: ReportOrigin.cancelled,
              pickupLabel: ride != null && ride.id == rideId ? ride.pickupLabel : null,
            ),
          );
        },
        style: ButtonStyle(
          minimumSize: const WidgetStatePropertyAll<Size>(Size(double.infinity, height)),
          padding: const WidgetStatePropertyAll<EdgeInsetsGeometry>(
            EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.sm),
          ),
          backgroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.black),
          foregroundColor: const WidgetStatePropertyAll<Color>(FidjuColors.white),
          textStyle: WidgetStatePropertyAll<TextStyle>(textStyle),
          side: const WidgetStatePropertyAll<BorderSide>(
            BorderSide(color: FidjuColors.white, width: 2),
          ),
          shape: WidgetStatePropertyAll<OutlinedBorder>(
            RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
          ),
        ),
        child: Text(l10n.reportEntry, textAlign: TextAlign.center, style: textStyle),
      ),
    );
  }
}
