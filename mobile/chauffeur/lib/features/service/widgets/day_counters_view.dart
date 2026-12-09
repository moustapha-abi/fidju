import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../day_counters.dart';
import '../service_format.dart';

/// Libellés des compteurs : `#B9BCB3` sur `#262626`, 7,86 (charte, AA et AAA).
const Color _labelColor = Color(0xFFB9BCB3);

/// Fond des cartes des compteurs (`#262626`, charte).
const Color _cardColor = Color(0xFF262626);

/// Les deux compteurs du jour (maquette `compteurs()`) : « Courses du jour » et
/// « Espèces à remettre », sur l'écran « Disponible » et sur « Course payée ». Lit
/// les valeurs du cœur à chaque affichage ; sans lecture, un tiret.
///
/// Avec [shiftId] (écran « Disponible »), relit ce service ; sans lui (« Course
/// payée »), relit le service que « Disponible » a déjà fait connaître.
class DayCountersView extends ConsumerStatefulWidget {
  const DayCountersView({super.key, this.shiftId});

  final String? shiftId;

  @override
  ConsumerState<DayCountersView> createState() => _DayCountersViewState();
}

class _DayCountersViewState extends ConsumerState<DayCountersView> {
  @override
  void initState() {
    super.initState();
    // Hors de la construction : un provider ne se modifie pas pendant `build`.
    scheduleMicrotask(() {
      if (!mounted) return;
      final DayCountersController controller = ref.read(dayCountersProvider.notifier);
      final String? shiftId = widget.shiftId;
      unawaited(shiftId == null ? controller.refreshCurrent() : controller.refresh(shiftId));
    });
  }

  @override
  Widget build(BuildContext context) {
    final DayCounters counters = ref.watch(dayCountersProvider);
    final AppLocalizations l10n = AppLocalizations.of(context);
    final int? rides = counters.rideCount;
    final int? cash = counters.cashCollectedXof;
    // Hauteur intrinsèque : les deux cartes gardent la même hauteur sans exiger une
    // hauteur bornée du parent (les écrans posent les compteurs dans un corps défilant).
    return IntrinsicHeight(
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Expanded(
            child: _Counter(
              key: const ValueKey<String>('compteur-courses'),
              label: l10n.countersRides,
              value: rides == null ? l10n.countersUnknown : rides.toString(),
              known: rides != null,
            ),
          ),
          const SizedBox(width: FidjuSpacing.sm),
          Expanded(
            child: _Counter(
              key: const ValueKey<String>('compteur-especes'),
              label: l10n.countersCash,
              value: cash == null ? l10n.countersUnknown : formatFcfa(cash),
              known: cash != null,
            ),
          ),
        ],
      ),
    );
  }
}

class _Counter extends StatelessWidget {
  const _Counter({super.key, required this.label, required this.value, required this.known});

  final String label;
  final String value;
  final bool known;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final AppLocalizations l10n = AppLocalizations.of(context);
    return Semantics(
      container: true,
      label: '$label : ${known ? value : l10n.countersUnknownSemantics}',
      child: ExcludeSemantics(
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: _cardColor,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
          ),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.mdPlus, vertical: FidjuSpacing.sm),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Text(label, style: text.bodyMedium!.copyWith(fontSize: 14, color: _labelColor)),
                // Un grand montant rétrécit plutôt que de passer à la ligne (maquette : sans retour).
                FittedBox(
                  fit: BoxFit.scaleDown,
                  alignment: AlignmentDirectional.centerStart,
                  child: Text(
                    value,
                    maxLines: 1,
                    style: text.displayLarge!.copyWith(fontSize: 23, color: FidjuColors.white),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
