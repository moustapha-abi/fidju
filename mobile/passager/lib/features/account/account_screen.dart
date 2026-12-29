import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import 'account_deletion_controller.dart';
import 'account_gateway.dart';
import 'account_routes.dart';

/// Numéro du compte connecté, en mémoire seulement, relu si le compte change.
final accountPhoneProvider = FutureProvider.autoDispose<String?>((Ref ref) async {
  final String? userId = ref.watch(
    sessionControllerProvider.select((AsyncValue<SessionState> s) {
      final SessionState? session = s.value;
      return session is SessionSignedIn ? session.userId : null;
    }),
  );
  if (userId == null) return null;
  return ref.watch(accountGatewayProvider).phoneNumber();
});

/// `+221770000012` (numéro fictif) écrit « +221 77 000 00 12 », sans coupure de ligne.
String formatAccountNumber(String number) {
  final RegExpMatch? parts = RegExp(
    r'^\+221([0-9]{2})([0-9]{3})([0-9]{2})([0-9]{2})$',
  ).firstMatch(number);
  if (parts == null) return number;
  return '+221\u00a0${parts[1]}\u00a0${parts[2]}\u00a0${parts[3]}\u00a0${parts[4]}';
}

/// Écran « Compte » (L1-ACC-03, maquette `p_sup_compte`) : le numéro du compte et « Supprimer mon
/// compte ».
class AccountScreen extends ConsumerWidget {
  const AccountScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final bool signedIn = ref.watch(
      sessionControllerProvider.select(
        (AsyncValue<SessionState> s) => s.value is SessionSignedIn,
      ),
    );
    final String? number = signedIn ? ref.watch(accountPhoneProvider).value : null;

    return Scaffold(
      backgroundColor: FidjuColors.white,
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(
            FidjuSpacing.xl,
            FidjuSpacing.sm,
            FidjuSpacing.xl,
            FidjuSpacing.xl,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: IconButton(
                  key: const ValueKey<String>('account-back'),
                  tooltip: l10n.accountBack,
                  icon: const Icon(Icons.arrow_back, color: FidjuColors.black),
                  onPressed: () => context.canPop() ? context.pop() : context.go('/'),
                ),
              ),
              Semantics(
                header: true,
                child: Text(l10n.accountTitle, style: text.headlineLarge),
              ),
              if (number != null) ...<Widget>[
                const SizedBox(height: FidjuSpacing.lg),
                MergeSemantics(
                  child: Container(
                    key: const ValueKey<String>('account-number'),
                    padding: const EdgeInsets.all(FidjuSpacing.lg),
                    decoration: BoxDecoration(
                      color: FidjuColors.gray50,
                      borderRadius: BorderRadius.circular(FidjuRadii.field),
                    ),
                    child: _NumberCard(number: formatAccountNumber(number)),
                  ),
                ),
              ],
              if (signedIn) ...<Widget>[
                const SizedBox(height: FidjuSpacing.lg),
                OutlinedButton(
                  key: const ValueKey<String>('account-delete'),
                  onPressed: () {
                    ref.read(accountDeletionProvider.notifier).open();
                    context.push(accountDeletionRoutePath);
                  },
                  style: OutlinedButton.styleFrom(
                    foregroundColor: FidjuColors.black,
                    minimumSize: const Size.fromHeight(64),
                    padding: const EdgeInsets.all(FidjuSpacing.lg),
                    side: const BorderSide(color: FidjuColors.gray200, width: 2),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(FidjuRadii.button),
                    ),
                  ),
                  child: Row(
                    children: <Widget>[
                      const ExcludeSemantics(child: Icon(Icons.delete_outline, size: 24)),
                      const SizedBox(width: FidjuSpacing.lg),
                      Expanded(
                        child: Text(
                          l10n.accountDeleteEntry,
                          style: text.labelLarge?.copyWith(fontWeight: FontWeight.w600),
                        ),
                      ),
                      const ExcludeSemantics(child: Icon(Icons.chevron_right, size: 24)),
                    ],
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// Icône, libellé et numéro. En grand texte, l'icône passe au-dessus (maquette) ; le numéro tient
/// toujours sur une ligne, réduit au besoin plutôt que coupé entre deux chiffres.
class _NumberCard extends StatelessWidget {
  const _NumberCard({required this.number});

  final String number;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    final bool stacked = MediaQuery.textScalerOf(context).scale(10) > 15;
    const Widget icon = ExcludeSemantics(
      child: Icon(Icons.phone_outlined, color: FidjuColors.black),
    );
    final Widget details = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Text(
          AppLocalizations.of(context).accountNumberLabel,
          style: text.bodySmall?.copyWith(color: FidjuColors.gray600),
        ),
        FittedBox(
          fit: BoxFit.scaleDown,
          alignment: AlignmentDirectional.centerStart,
          child: Text(number, style: text.titleLarge),
        ),
      ],
    );
    if (stacked) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[icon, const SizedBox(height: FidjuSpacing.sm), details],
      );
    }
    return Row(
      children: <Widget>[
        icon,
        const SizedBox(width: FidjuSpacing.lg),
        Expanded(child: details),
      ],
    );
  }
}
