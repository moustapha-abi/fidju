import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../identity/connected_driver_controller.dart';

/// Ligne « Connecté : Prénom N. » (issue #837), pictogramme et texte, sur l'accueil et dans
/// la confirmation « Ce n'est pas moi ». À grand texte elle passe à la ligne, sans troncature.
class ConnectedDriverLine extends StatelessWidget {
  const ConnectedDriverLine({super.key, required this.name});

  final String name;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextStyle style = FidjuTypography.of(context).labelLarge!.copyWith(fontWeight: FontWeight.w600);
    final String full = l10n.serviceConnectedDriver(name);
    final int at = full.lastIndexOf(name);
    return MergeSemantics(
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          const ExcludeSemantics(child: Icon(Icons.person_outline, size: 24, color: FidjuColors.black)),
          const SizedBox(width: FidjuSpacing.smPlus),
          Expanded(
            child: Text.rich(
              TextSpan(
                children: <InlineSpan>[
                  TextSpan(text: full.substring(0, at)),
                  TextSpan(text: name, style: const TextStyle(fontWeight: FontWeight.w800)),
                  TextSpan(text: full.substring(at + name.length)),
                ],
              ),
              style: style,
            ),
          ),
        ],
      ),
    );
  }
}

/// Relit le nom à chaque arrivée sur l'accueil ; ne dessine rien.
class ConnectedDriverRefresh extends ConsumerStatefulWidget {
  const ConnectedDriverRefresh({super.key});

  @override
  ConsumerState<ConnectedDriverRefresh> createState() => _ConnectedDriverRefreshState();
}

class _ConnectedDriverRefreshState extends ConsumerState<ConnectedDriverRefresh> {
  @override
  void initState() {
    super.initState();
    Future<void>.microtask(() {
      if (mounted) unawaited(ref.read(connectedDriverProvider.notifier).refresh());
    });
  }

  @override
  Widget build(BuildContext context) => const SizedBox.shrink();
}
