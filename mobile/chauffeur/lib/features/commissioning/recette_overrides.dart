import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;

import '../auth/auth_providers.dart';
import 'commissioning_controller.dart';

/// Surcharges propres à la compilation de recette, **ajoutées** à celles de l'app (un seul
/// `ProviderScope`) : le mode recette (porte « Identifiant et clé », route de l'écran de la clé),
/// le même stockage et la même clé que la mise en service, et le contrôle de la clé après chaque
/// connexion réussie.
///
/// Jamais utilisées hors recette : seule `RecetteGate` les produit.
List<Override> recetteAppOverrides(CommissioningController controller) => <Override>[
  recetteModeProvider.overrideWithValue(true),
  commissioningStoreProvider.overrideWithValue(controller.store),
  tabletKeySourceProvider.overrideWithValue(controller.keys),
  signedInHookProvider.overrideWith(
    (Ref ref) =>
        () => controller.onSignedIn(),
  ),
];
