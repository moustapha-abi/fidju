import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';

/// Adresse de l'écran « Clé du téléphone ». Déclarée dans le routeur seulement en recette.
const String commissioningKeyLocation = '/cle-telephone';

/// Porte « Identifiant et clé » de l'écran de connexion de recette : native, **hors de la vue web**,
/// donc visible quel que soit l'état de la page de Keycloak et du réseau. Lien souligné avec un
/// cadenas, zone tactile de 64 dp. Compilation de recette seulement : l'écran de connexion ne la
/// construit que si `recetteModeProvider` est vrai.
class RecetteDoor extends StatelessWidget {
  const RecetteDoor({super.key});

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.sm),
    child: Center(
      child: FidjuButton(
        label: AppLocalizations.of(context).commissioningDoor,
        icon: Icons.lock_outline,
        variant: FidjuButtonVariant.link,
        onPressed: () => context.push(commissioningKeyLocation),
      ),
    ),
  );
}
