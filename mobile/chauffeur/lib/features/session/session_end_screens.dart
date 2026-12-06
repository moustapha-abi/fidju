import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../service/widgets/service_button.dart';
import '../service/widgets/service_notice.dart';
import '../service/widgets/service_scaffold.dart';

/// Réseau présent ou non, relu au fil de l'eau tant que l'écran « Session expirée »
/// est affiché. Une lecture impossible vaut « réseau présent » : on n'affiche pas une
/// raison qu'on ne peut pas établir.
final StreamProvider<bool> sessionEndOnlineProvider = StreamProvider.autoDispose<bool>((Ref ref) async* {
  final NetworkStatus network = ref.watch(networkStatusProvider);
  try {
    yield await network.isOnline;
  } on Object {
    yield true;
  }
  yield* network.onlineChanges;
});

/// « Votre session a expiré » : la session a pris fin sans que le chauffeur l'ait
/// demandé (renouvellement refusé ou échu, `401`).
///
/// N'affirme rien sur le service ni sur les actions en attente d'envoi (sources
/// contradictoires, proposition 32 de `docs/design/README.md`). « Me reconnecter »
/// ouvre la connexion ; sans réseau l'écran le dit, le bouton reste actif (la
/// connexion donne alors son propre message).
class SessionExpiredScreen extends ConsumerWidget {
  const SessionExpiredScreen({super.key, required this.signInLocation});

  /// Adresse de l'écran de connexion.
  final String signInLocation;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final bool offline = ref.watch(sessionEndOnlineProvider).value == false;
    return ServiceScaffold(
      body: ServiceNotice(
        icon: Icons.schedule,
        iconColor: FidjuColors.black,
        title: l10n.sessionExpiredTitle,
        text: l10n.sessionExpiredText,
        extra: offline ? l10n.sessionExpiredOffline : null,
      ),
      actions: <Widget>[
        ServiceButton(
          label: l10n.sessionExpiredReconnect,
          onPressed: () => context.go(signInLocation),
        ),
      ],
    );
  }
}

/// « Ce téléphone est désactivé » : le cœur a refusé une requête avec
/// `403 TABLET_REVOKED`.
///
/// Écran sans action : le téléphone ne réessaie pas. Le tricycle et le numéro du
/// téléphone ne sont pas affichés : l'app ne les connaît plus à ce stade (l'état du
/// service est vidé à la fin de session) et n'invente aucune valeur. N'affirme rien
/// sur la remise en service (proposition 33).
class DeviceDisabledScreen extends StatelessWidget {
  const DeviceDisabledScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return PopScope(
      canPop: false,
      child: ServiceScaffold(
        body: ServiceNotice(
          icon: Icons.lock_outline,
          iconColor: FidjuColors.black,
          title: l10n.deviceDisabledTitle,
          text: l10n.deviceDisabledText,
          extra: l10n.deviceDisabledNote,
        ),
      ),
    );
  }
}
