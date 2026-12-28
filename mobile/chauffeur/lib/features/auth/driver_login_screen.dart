import 'dart:async';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:intl/intl.dart';

import '../../l10n/generated/app_localizations.dart';
import '../commissioning/commissioning_controller.dart' show recetteModeProvider;
import '../commissioning/commissioning_widgets.dart' show RecetteBand, RecetteWarning;
import '../commissioning/recette_door.dart';
import 'auth_providers.dart';
import 'driver_auth_config.dart';
import 'driver_login_controller.dart';
import 'driver_login_failure.dart';
import 'login_navigation_policy.dart';
import 'login_web_view.dart';
import 'secure_screen.dart';

/// Écran « Connexion chauffeur » (portrait 360 × 800 dp, charte « Téléphone du
/// chauffeur » ; ADR 0055, décision 3).
///
/// Partie haute native sur fond noir : logo, heure et date de Dakar, rappels.
/// Zone blanche à coins arrondis : la page de Keycloak dans la vue web, ou un
/// message natif (en cours, sans réseau, échec). Le matricule et le mot de passe
/// sont saisis dans la page de Keycloak, jamais prérempli ni mémorisé.
///
/// Le numéro du tricycle et celui du téléphone ne sont pas affichés : aucune
/// route du contrat ni valeur de configuration ne les donne avant la connexion.
class DriverLoginScreen extends ConsumerStatefulWidget {
  const DriverLoginScreen({super.key});

  @override
  ConsumerState<DriverLoginScreen> createState() => _DriverLoginScreenState();
}

class _DriverLoginScreenState extends ConsumerState<DriverLoginScreen> {
  SecureScreen? _secureScreen;

  @override
  void initState() {
    super.initState();
    _secureScreen = ref.read(secureScreenProvider);
    // FLAG_SECURE tant que l'écran est affiché ; première demande de connexion.
    unawaited(_secureScreen!.setSecure(secure: true));
    Future<void>.microtask(() => ref.read(driverLoginControllerProvider.notifier).begin());
  }

  @override
  void dispose() {
    unawaited(_secureScreen?.setSecure(secure: false));
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    // La session s'ouvre : l'accueil prend le relais (la garde le ferait aussi).
    ref.listen<AsyncValue<SessionState>>(sessionControllerProvider, (_, AsyncValue<SessionState> next) {
      if (next.value is SessionSignedIn) context.go('/');
    });
    final bool keyboardOpen = MediaQuery.viewInsetsOf(context).bottom > 0;
    // Compilation de recette seulement (ADR 0087) : la porte vers l'écran de la clé est native,
    // hors de la vue web, donc présente même sans réseau ou si la page de Keycloak est en erreur.
    final bool recette = ref.watch(recetteModeProvider);

    return Scaffold(
      backgroundColor: FidjuColors.black,
      body: LayoutBuilder(
        builder: (BuildContext context, BoxConstraints constraints) => Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            // La partie haute défile d'elle-même quand le texte est très agrandi :
            // la zone de la page garde toujours au moins [_minZoneHeight].
            ConstrainedBox(
              constraints: BoxConstraints(
                maxHeight: math.max(0, constraints.maxHeight - _minZoneHeight - (recette ? _doorHeight : 0)),
              ),
              child: SingleChildScrollView(
                child: SafeArea(bottom: false, child: _NativeHeader(collapsed: keyboardOpen)),
              ),
            ),
            Expanded(
              child: DecoratedBox(
                decoration: const BoxDecoration(
                  color: FidjuColors.white,
                  borderRadius: BorderRadius.vertical(top: Radius.circular(FidjuRadii.dialog)),
                ),
                child: ClipRRect(
                  borderRadius: const BorderRadius.vertical(top: Radius.circular(FidjuRadii.dialog)),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: <Widget>[
                      Expanded(
                        child: Semantics(
                          container: true,
                          label: l10n.loginTitle,
                          child: const _LoginZone(),
                        ),
                      ),
                      if (recette) const SafeArea(top: false, child: RecetteDoor()),
                    ],
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Hauteur minimale de la zone de la page de connexion, en dp.
const double _minZoneHeight = 300;

/// Hauteur réservée à la porte « Identifiant et clé » (compilation de recette), en dp : la
/// zone de la page garde ses 300 dp.
const double _doorHeight = 80;

class _NativeHeader extends ConsumerWidget {
  const _NativeHeader({required this.collapsed});

  final bool collapsed;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(FidjuSpacing.lg, FidjuSpacing.sm, FidjuSpacing.lg, FidjuSpacing.lg),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: <Widget>[
          Row(
            children: <Widget>[
              FidjuLogo(semanticLabel: l10n.logoLabel),
              const SizedBox(width: FidjuSpacing.sm),
              const Expanded(child: _Clock()),
            ],
          ),
          if (!collapsed) ...<Widget>[
            if (ref.watch(recetteModeProvider)) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              const RecetteBand(),
            ],
            const SizedBox(height: FidjuSpacing.md),
            _Reminder(
              icon: Icons.schedule,
              text: l10n.loginSignOutReminder,
              style: text.bodyLarge?.copyWith(color: FidjuColors.white, fontWeight: FontWeight.w700),
            ),
            const SizedBox(height: FidjuSpacing.sm),
            Divider(height: 1, thickness: 1, color: FidjuColors.white.withValues(alpha: 0.2)),
            const SizedBox(height: FidjuSpacing.sm),
            _Reminder(
              icon: Icons.info_outline,
              text: l10n.loginOffDutyReminder,
              style: text.bodySmall?.copyWith(color: FidjuColors.gray200, fontWeight: FontWeight.w500),
            ),
          ],
        ],
      ),
    );
  }
}

/// Rappel de la partie haute : pictogramme décoratif (le texte est le libellé)
/// suivi du texte, qui reste entier à l'écran.
class _Reminder extends StatelessWidget {
  const _Reminder({required this.icon, required this.text, required this.style});

  final IconData icon;
  final String text;
  final TextStyle? style;

  @override
  Widget build(BuildContext context) => Row(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: <Widget>[
      ExcludeSemantics(child: Icon(icon, size: 24, color: FidjuColors.yellow)),
      const SizedBox(width: FidjuSpacing.sm),
      Expanded(child: Text(text, style: style)),
    ],
  );
}

/// Heure et date de Dakar, mises à jour à la minute.
class _Clock extends ConsumerStatefulWidget {
  const _Clock();

  @override
  ConsumerState<_Clock> createState() => _ClockState();
}

class _ClockState extends ConsumerState<_Clock> {
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    _timer = Timer.periodic(const Duration(seconds: 15), (_) {
      if (mounted) setState(() {});
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final DateTime now = ref.watch(sessionClockProvider)();
    final DateTime dakar = DakarTime.toDakar(now);
    final String date = toBeginningOfSentenceCase(DateFormat('EEEE d MMMM', 'fr').format(dakar)) ?? '';
    final TextTheme text = Theme.of(context).textTheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.end,
      children: <Widget>[
        Text(
          DakarTime.formatTime(now),
          style: text.displayLarge?.copyWith(color: FidjuColors.white, fontSize: 36),
        ),
        Text(date, textAlign: TextAlign.end, style: text.bodySmall?.copyWith(color: FidjuColors.gray200)),
      ],
    );
  }
}

class _LoginZone extends ConsumerWidget {
  const _LoginZone();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final DriverLoginState login =
        ref.watch(driverLoginControllerProvider).value ?? const DriverLoginState.idle();
    final DriverLoginController controller = ref.read(driverLoginControllerProvider.notifier);

    switch (login.phase) {
      case DriverLoginPhase.idle:
      case DriverLoginPhase.preparing:
      case DriverLoginPhase.exchanging:
        return Center(child: LoadingState(message: l10n.loginLoading));
      case DriverLoginPhase.ready:
        final DriverAuthConfig config = ref.read(driverAuthConfigProvider);
        return Semantics(
          label: l10n.loginWebViewLabel,
          child: ref.read(loginWebViewBuilderProvider)(
            context,
            LoginWebViewParams(
              initialUrl: login.authorizationUrl!,
              policy: LoginNavigationPolicy(config),
              onReturn: (Uri url) => unawaited(controller.handleReturn(url)),
              onFailure: controller.pageFailed,
            ),
          ),
        );
      case DriverLoginPhase.failed:
        return _FailureView(
          login: login,
          recette: ref.watch(recetteModeProvider),
          onRetry: () => unawaited(controller.begin()),
        );
    }
  }
}

class _FailureView extends StatelessWidget {
  const _FailureView({required this.login, required this.recette, required this.onRetry});

  final DriverLoginState login;

  /// Compilation de recette : ajoute la ligne « si ce téléphone n'est pas encore enrôlé ».
  final bool recette;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = Theme.of(context).textTheme;
    final DriverLoginFailure failure = login.failure ?? DriverLoginFailure.serverError;
    final bool offline = failure == DriverLoginFailure.noNetwork;
    final String message = switch (failure) {
      DriverLoginFailure.noNetwork =>
        login.failureCount > 1 ? l10n.loginStillNoNetwork : l10n.loginNoNetwork,
      DriverLoginFailure.insecureConnection => l10n.loginInsecure,
      DriverLoginFailure.cancelled => l10n.loginCancelled,
      DriverLoginFailure.serverError => l10n.loginServerError,
      DriverLoginFailure.invalidToken => l10n.loginInvalidToken,
    };
    return Padding(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          // Le message défile si besoin ; « Réessayer » reste fixé en bas de la zone.
          Expanded(
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: <Widget>[
                  if (offline)
                    Semantics(
                      header: true,
                      child: Text(l10n.loginNoNetworkTitle, style: text.headlineLarge),
                    ),
                  if (offline) const SizedBox(height: FidjuSpacing.sm),
                  Semantics(
                    liveRegion: true,
                    child: DecoratedBox(
                      decoration: BoxDecoration(
                        color: offline ? FidjuColors.gray50 : FidjuColors.redLight,
                        border: Border.all(color: offline ? FidjuColors.gray200 : FidjuColors.red),
                        borderRadius: BorderRadius.circular(FidjuRadii.card),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.all(FidjuSpacing.lg),
                        child: Text(message, style: text.bodyLarge),
                      ),
                    ),
                  ),
                  if (recette && failure == DriverLoginFailure.serverError) ...<Widget>[
                    const SizedBox(height: FidjuSpacing.md),
                    RecetteWarning(text: l10n.commissioningLoginRefused),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: FidjuSpacing.lg),
          FidjuButton(label: l10n.loginRetry, onPressed: onRetry),
        ],
      ),
    );
  }
}
