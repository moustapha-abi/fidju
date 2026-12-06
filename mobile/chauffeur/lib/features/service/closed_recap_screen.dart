import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import 'closed_recap.dart';
import 'service_format.dart';
import 'shift_gateway.dart';
import 'shift_models.dart';
import 'shift_summary.dart';
import 'widgets/service_button.dart';
import 'widgets/service_scaffold.dart';

/// Pose le récapitulatif du service fermé au-dessus de toute l'app tant qu'il
/// existe : la session se termine dès l'acceptation du cœur et l'écran de
/// connexion ne doit pas le recouvrir avant « Terminer ». À placer dans le
/// `builder` de l'application.
class ClosedRecapOverlay extends ConsumerWidget {
  const ClosedRecapOverlay({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final ClosedRecap? recap = ref.watch(closedRecapProvider);
    if (recap == null) return child;
    return const ClosedRecapScreen();
  }
}

/// Service fermé par le cœur : récapitulatif, remise de caisse créée par le
/// système (le chauffeur ne saisit aucun montant) et état de la fin de session.
class ClosedRecapScreen extends ConsumerWidget {
  const ClosedRecapScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final ClosedRecap? recap = ref.watch(closedRecapProvider);
    if (recap == null) return const SizedBox.shrink();
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final ClosedRecapController controller = ref.read(closedRecapProvider.notifier);
    final ShiftSummary summary = recap.summary;
    final VehicleInfo? vehicle = recap.vehicle;
    final String? vehicleTitle = vehicle == null
        ? null
        : vehicle.fleetNumber != null
        ? l10n.serviceHeaderVehicleFleet(vehicle.fleetNumber!)
        : vehicle.plateNumber;
    final String? vehicleSubtitle = vehicle?.fleetNumber == null ? null : vehicle!.plateNumber;
    final DateTime endedAt = summary.endedAt ?? ref.read(serviceClockProvider)();
    final int? startKm = recap.startOdometerKm;
    final int? endKm = recap.endOdometerKm;
    final String? id = summary.cashHandoverId;
    final String? reference = id == null
        ? null
        : id.length > 8
        ? id.substring(0, 8).toUpperCase()
        : id.toUpperCase();
    final String hint = recap.signOutFailed
        ? l10n.closeSignOutFailed
        : recap.signedOut
        ? l10n.closeSignedOutHint
        : l10n.closeSigningOut;
    // « Terminer » : revenir à la connexion une fois déconnecté, ou réessayer la
    // fin de session si elle a échoué ; inactif pendant la fin de session.
    final VoidCallback? onFinish = recap.signedOut
        ? controller.dismiss
        : recap.signOutFailed
        ? () => controller.retrySignOut()
        : null;
    // Le retour du système ne quitte jamais le récapitulatif.
    return PopScope(
      canPop: false,
      child: ServiceScaffold(
        scrollHint: true,
        vehicleTitle: vehicleTitle,
        vehicleSubtitle: vehicleSubtitle,
        body: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            // Titre sur une ligne avec sa coche : le récapitulatif tient au premier écran
            // (bloc « Espèces à remettre » et lignes de courses visibles sans défiler).
            Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: <Widget>[
                const ExcludeSemantics(
                  child: Icon(Icons.check_circle_outline, size: 32, color: FidjuColors.green),
                ),
                const SizedBox(width: FidjuSpacing.sm),
                Expanded(
                  child: Semantics(
                    header: true,
                    liveRegion: true,
                    child: Text(
                      l10n.closeDoneTitle(DakarTime.formatTime(endedAt)),
                      style: text.headlineLarge!.copyWith(fontSize: 22),
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: FidjuSpacing.sm),
            // Le montant à remettre vient tout de suite après le titre : c'est la seule
            // chose que le chauffeur doit faire ensuite.
            Container(
              padding: const EdgeInsets.all(FidjuSpacing.md),
              decoration: BoxDecoration(
                color: FidjuColors.yellowLight,
                borderRadius: BorderRadius.circular(FidjuRadii.card),
                border: Border.all(color: FidjuColors.yellow, width: 2),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  Text(l10n.closeDoneCashLabel, style: text.labelMedium),
                  FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerLeft,
                    child: Text(
                      formatFcfa(summary.cashCollectedXof),
                      softWrap: false,
                      style: text.displayLarge!.copyWith(fontWeight: FontWeight.w800, fontSize: 40),
                    ),
                  ),
                  Text(l10n.closeDoneCashHint, style: text.bodyMedium),
                ],
              ),
            ),
            const SizedBox(height: FidjuSpacing.md),
            Semantics(
              header: true,
              child: Text(l10n.closeRecapTitle, style: text.titleLarge!.copyWith(fontSize: 19)),
            ),
            const SizedBox(height: FidjuSpacing.xs),
            _RecapLine(label: l10n.closeRecapRides, value: '${summary.rideCount}'),
            _RecapLine(label: l10n.closeRecapHelee, value: '${summary.heleeRideCount}'),
            _RecapLine(
              label: l10n.closeRecapUnpaid,
              value: '${summary.unpaidRideCount}',
              attention: summary.unpaidRideCount > 0,
            ),
            // La règle de la remise se lit juste sous la ligne qu'elle explique.
            if (summary.unpaidRideCount > 0)
              Padding(
                padding: const EdgeInsets.fromLTRB(
                  FidjuSpacing.xs,
                  0,
                  FidjuSpacing.xs,
                  FidjuSpacing.sm,
                ),
                child: Text(l10n.closeRecapUnpaidNote, style: text.bodyMedium),
              ),
            _RecapLine(label: l10n.closeRecapCash, value: formatFcfa(summary.cashCollectedXof)),
            _RecapLine(label: l10n.closeRecapMobile, value: formatFcfa(summary.mobileMoneyCollectedXof)),
            _RecapGroup(
              title: l10n.closeRecapHours,
              startLabel: l10n.closeRecapStart,
              endLabel: l10n.closeRecapEnd,
              start: DakarTime.formatTime(summary.startedAt),
              end: DakarTime.formatTime(endedAt),
            ),
            if (startKm != null && endKm != null)
              _RecapGroup(
                title: l10n.closeRecapOdometer,
                startLabel: l10n.closeRecapStart,
                endLabel: l10n.closeRecapEnd,
                start: formatKmWithUnit(startKm),
                end: formatKmWithUnit(endKm),
              ),
            if (summary.unpaidRideCount == 0) ...<Widget>[
              const SizedBox(height: FidjuSpacing.sm),
              Text(l10n.closeRecapHandoverAuto, style: text.bodyMedium),
            ],
            const SizedBox(height: FidjuSpacing.md),
            Text(l10n.closeDoneHandover, style: text.bodyLarge),
            if (reference != null)
              Text(
                l10n.closeDoneReference(reference),
                style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
              ),
            // La consigne de fin de session vient après le récapitulatif : elle défile
            // avec lui, au-dessus de « Terminer » qui reste fixe.
            const SizedBox(height: FidjuSpacing.lg),
            ReasonLine(text: hint, done: recap.signedOut),
          ],
        ),
        actions: <Widget>[
          ServiceButton(label: l10n.closeFinish, busy: recap.signingOut, onPressed: onFinish),
        ],
      ),
    );
  }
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
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm),
      decoration: BoxDecoration(
        color: attention ? FidjuColors.yellowLight : FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: attention ? FidjuColors.yellow : FidjuColors.gray200, width: 2),
      ),
      child: Row(
        children: <Widget>[
          Expanded(child: Text(label, style: text.labelMedium!.copyWith(color: FidjuColors.black))),
          const SizedBox(width: FidjuSpacing.sm),
          _RecapValue(value),
        ],
      ),
    );
  }
}

/// Valeur d'une ligne, alignée à droite : un nombre ne se coupe jamais, il
/// rétrécit si la place manque.
class _RecapValue extends StatelessWidget {
  const _RecapValue(this.value);

  final String value;

  @override
  Widget build(BuildContext context) => Flexible(
    child: FittedBox(
      fit: BoxFit.scaleDown,
      alignment: Alignment.centerRight,
      child: Text(
        value,
        softWrap: false,
        textAlign: TextAlign.end,
        style: FidjuTypography.of(context).titleLarge!.copyWith(fontWeight: FontWeight.w800),
      ),
    ),
  );
}

/// Bloc à deux lignes « Début » et « Fin » (horaire, kilométrage), valeurs à droite.
class _RecapGroup extends StatelessWidget {
  const _RecapGroup({
    required this.title,
    required this.startLabel,
    required this.endLabel,
    required this.start,
    required this.end,
  });

  final String title;
  final String startLabel;
  final String endLabel;
  final String start;
  final String end;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    Widget row(String label, String value) => Padding(
      padding: const EdgeInsets.only(top: FidjuSpacing.xs),
      child: Row(
        children: <Widget>[
          Expanded(child: Text(label, style: text.bodyLarge)),
          const SizedBox(width: FidjuSpacing.sm),
          _RecapValue(value),
        ],
      ),
    );
    return Container(
      margin: const EdgeInsets.only(bottom: FidjuSpacing.xs),
      padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.smPlus),
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.gray200, width: 2),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Text(title, style: text.labelMedium!.copyWith(color: FidjuColors.black)),
          row(startLabel, start),
          row(endLabel, end),
        ],
      ),
    );
  }
}
