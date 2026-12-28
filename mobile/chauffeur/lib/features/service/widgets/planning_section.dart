import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../planning/planning_controller.dart';
import '../planning/planning_format.dart';
import '../planning/planning_models.dart';
import '../planning/planning_state.dart';
import '../shift_gateway.dart';
import 'service_button.dart';
import 'service_notice.dart';

/// Planning du chauffeur sur l'accueil hors service (maquette `c_planning`) : titre,
/// une ligne par créneau (jour, heures de Dakar, tricycle), créneau du jour mis en
/// avant. Lecture échouée : dernière version reçue avec sa date, ou, faute de version,
/// un message honnête (jamais un planning vide présenté comme « pas de créneau »).
/// [showRefresh] à faux retire « Actualiser le planning » (les messages restent) : sur
/// « Votre service », « Actualiser » relit déjà le service et recrée la section.
class PlanningSection extends ConsumerStatefulWidget {
  const PlanningSection({super.key, this.showRefresh = true});

  /// Propose « Actualiser le planning » après une lecture échouée.
  final bool showRefresh;

  @override
  ConsumerState<PlanningSection> createState() => _PlanningSectionState();
}

class _PlanningSectionState extends ConsumerState<PlanningSection> {
  @override
  void initState() {
    super.initState();
    // Chaque arrivée sur l'accueil relit le planning (sans période fixée). Sans effet si
    // la première lecture est déjà en cours ; en échec, la dernière version reste affichée
    // avec sa date de réception.
    Future<void>.microtask(() {
      if (mounted) unawaited(ref.read(planningControllerProvider.notifier).refresh());
    });
  }

  @override
  Widget build(BuildContext context) {
    final PlanningState state = ref.watch(planningControllerProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final DateTime now = ref.read(serviceClockProvider)();
    final List<PlannedShift>? shifts = state.shifts;
    final DateTime? receivedAt = state.receivedAt;
    final bool stale = state.failed && state.hasVersion;
    final Widget refreshButton = ServiceButton(
      label: l10n.planningRefresh,
      kind: ServiceButtonKind.secondary,
      icon: Icons.refresh,
      onPressed: () => unawaited(ref.read(planningControllerProvider.notifier).refresh()),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(header: true, child: Text(l10n.planningTitle, style: text.titleLarge)),
        const SizedBox(height: FidjuSpacing.sm),
        if (stale && receivedAt != null)
          Padding(
            padding: const EdgeInsets.only(bottom: FidjuSpacing.md),
            child: Semantics(
              liveRegion: true,
              child: Text(
                planningLastReceived(l10n, receivedAt),
                style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
              ),
            ),
          ),
        // Dernière version affichée : « Actualiser » sous sa date, au-dessus des créneaux,
        // pour rester visible sans défiler (relecture design des captures).
        if (widget.showRefresh && stale && !state.loading) ...<Widget>[
          refreshButton,
          const SizedBox(height: FidjuSpacing.md),
        ],
        if (shifts == null && state.loading)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: FidjuSpacing.lg),
            child: Center(child: ServiceBusy(message: l10n.planningLoading)),
          )
        else if (shifts == null)
          ReasonLine(text: l10n.planningUnavailable)
        else if (shifts.isEmpty)
          ReasonLine(text: l10n.planningEmpty)
        else
          for (int i = 0; i < shifts.length; i++) ...<Widget>[
            if (i > 0) const SizedBox(height: FidjuSpacing.sm),
            PlanningTile(shift: shifts[i], now: now),
          ],
        // Sans version reçue, le bouton suit le message d'échec.
        if (widget.showRefresh && state.failed && !state.loading && !stale) ...<Widget>[
          const SizedBox(height: FidjuSpacing.md),
          refreshButton,
        ],
      ],
    );
  }
}

/// Une ligne du planning : jour et heures à gauche, tricycle à droite. Le créneau du jour
/// est sur fond jaune clair cerclé de jaune (pas seulement une couleur : le jour est écrit).
class PlanningTile extends StatelessWidget {
  const PlanningTile({super.key, required this.shift, required this.now});

  final PlannedShift shift;
  final DateTime now;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final bool today = planningDayOffset(shift.startsAt, now) == 0;
    return MergeSemantics(
      child: Container(
        constraints: const BoxConstraints(minHeight: 68),
        padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm),
        decoration: BoxDecoration(
          color: today ? FidjuColors.yellowLight : FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.field),
          border: Border.all(color: today ? FidjuColors.yellow : FidjuColors.gray200, width: today ? 2.5 : 1.5),
        ),
        child: Row(
          children: <Widget>[
            // Heures 3/5 de la largeur au plus, tricycle 2/5 : aucun débordement en grand texte.
            Expanded(
              flex: 3,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text(
                    planningDayLabel(l10n, shift.startsAt, now),
                    style: text.bodyMedium!.copyWith(fontSize: 14, fontWeight: FontWeight.w600, color: FidjuColors.gray600),
                  ),
                  // Heures sur une seule ligne, jamais coupées après le tiret : réduites
                  // plutôt que tronquées si la place manque (grands textes).
                  FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerLeft,
                    child: Text(
                      planningHours(shift),
                      maxLines: 1,
                      softWrap: false,
                      style: text.titleLarge!.copyWith(
                        fontSize: 22,
                        fontWeight: FontWeight.w800,
                        height: 1.2,
                        fontFeatures: const <FontFeature>[FontFeature.tabularFigures()],
                      ),
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(width: FidjuSpacing.md),
            // Le tricycle à droite, à sa largeur dans la limite de 2/5 ; il passe à la ligne en grand texte.
            Flexible(
              flex: 2,
              child: Text(
                planningVehicle(l10n, shift.vehicle),
                textAlign: TextAlign.end,
                style: text.bodyLarge!.copyWith(fontSize: 16, fontWeight: FontWeight.w600),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
