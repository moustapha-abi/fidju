import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/generated/app_localizations.dart';
import '../../auth/return_location.dart';
import '../order/order_controller.dart';
import 'price_estimate.dart';
import 'price_providers.dart';
import 'price_route.dart';
import 'promo_controller.dart';
import 'xof_format.dart';

/// Bloc « code promo » de l'écran « Prix et paiement » (L1-PRC-02, maquette :
/// proposition 74) : la ligne d'ajout, puis le champ et son message, ou le code
/// appliqué. La commande reste possible après tout refus.
class PromoSection extends ConsumerStatefulWidget {
  /// Crée le bloc.
  const PromoSection({super.key});

  @override
  ConsumerState<PromoSection> createState() => _PromoSectionState();
}

class _PromoSectionState extends ConsumerState<PromoSection> {
  late final TextEditingController _input;

  @override
  void initState() {
    super.initState();
    // Créé ici et non à la première lecture : `ref` n'est plus lisible à la fermeture.
    _input = TextEditingController(text: ref.read(promoProvider).input);
  }

  @override
  void dispose() {
    _input.dispose();
    super.dispose();
  }

  /// Change le code : l'échec de commande affiché ne concerne plus la suivante.
  void _change(void Function(PromoController controller) action) {
    ref.read(orderProvider.notifier).clearFailure();
    action(ref.read(promoProvider.notifier));
  }

  /// Retire le code et redemande le prix sans code.
  void _continueWithoutCode() {
    _change((PromoController controller) => controller.reset());
    ref.read(priceEstimateProvider.notifier).retry();
  }

  void _apply() {
    FocusManager.instance.primaryFocus?.unfocus();
    _change((PromoController controller) => unawaited(controller.apply()));
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final PromoState promo = ref.watch(promoProvider);
    // Pendant l'envoi de la commande, le code ne change pas.
    final bool sending = ref.watch(
      orderProvider.select((OrderState s) => s.phase == OrderPhase.sending),
    );
    // La saisie suit l'état quand il change seul (code retiré, mis en majuscules).
    ref.listen<PromoState>(promoProvider, (PromoState? previous, PromoState next) {
      if (_input.text != next.input) _input.text = next.input;
    });

    final PriceEstimate? applied = promo.applied;
    final Widget child;
    if (applied != null) {
      child = Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          if (promo.afterLogin) ...<Widget>[
            _Message(icon: Icons.info_outline, text: l10n.promoSignedIn),
            const SizedBox(height: FidjuSpacing.sm),
          ],
          _Applied(
            estimate: applied,
            onRemove: sending
                ? null
                : () => _change((PromoController controller) => controller.reset()),
          ),
        ],
      );
    } else if (!promo.open) {
      child = _AddLine(
        onTap: sending ? null : () => _change((PromoController controller) => controller.open()),
      );
    } else {
      child = _form(context, l10n, promo, sending);
    }
    return KeyedSubtree(key: const ValueKey<String>('promo-section'), child: child);
  }

  Widget _form(BuildContext context, AppLocalizations l10n, PromoState promo, bool sending) {
    final bool busy = promo.verifying || sending;
    final Widget field = AbsorbPointer(
      absorbing: busy,
      child: FidjuTextField(
        label: l10n.promoFieldLabel,
        icon: Icons.sell_outlined,
        controller: _input,
        privateInput: true,
        textInputAction: TextInputAction.done,
        onChanged: (String value) =>
            _change((PromoController controller) => controller.type(value)),
        onSubmitted: busy ? null : (_) => _apply(),
      ),
    );
    final Widget button = FidjuButton(
      key: const ValueKey<String>('promo-apply'),
      label: l10n.promoApply,
      variant: FidjuButtonVariant.dark,
      onPressed: busy ? null : _apply,
      disabledReason: !busy
          ? null
          : promo.verifying
          ? l10n.promoVerifying
          : l10n.priceOrderSending,
      busy: promo.verifying,
    );
    // Grand texte : le bouton passe sous le champ. Pendant la vérification aussi,
    // le bouton portant alors le message d'attente.
    final bool stacked = busy || MediaQuery.textScalerOf(context).scale(10) >= 13;
    final PromoNotice? notice = promo.notice;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (stacked) ...<Widget>[
          field,
          const SizedBox(height: FidjuSpacing.sm),
          button,
        ] else
          Row(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: <Widget>[
              Expanded(child: field),
              const SizedBox(width: FidjuSpacing.sm),
              IntrinsicWidth(child: button),
            ],
          ),
        if (notice != null) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          _Notice(
            icon: switch (notice) {
              PromoNotice.visitor => Icons.lock_outline,
              PromoNotice.offline => Icons.wifi_off_outlined,
              _ => Icons.info_outline,
            },
            text: switch (notice) {
              PromoNotice.empty => l10n.promoEmpty,
              PromoNotice.visitor => l10n.promoVisitor,
              PromoNotice.invalid => l10n.promoInvalid,
              PromoNotice.exhausted => l10n.promoExhausted,
              PromoNotice.passengerLimit => l10n.promoAlreadyUsed,
              PromoNotice.tooManyAttempts => _tooManyAttempts(l10n, promo.retryAfter),
              PromoNotice.offline => l10n.promoOffline,
              PromoNotice.rateLimited => l10n.priceRateLimitedMessage,
              PromoNotice.accountDisabled => l10n.loginErrorAccountDisabled,
              PromoNotice.unverified => l10n.promoUnverified,
            },
            action: switch (notice) {
              PromoNotice.visitor => FidjuButton(
                key: const ValueKey<String>('promo-login'),
                label: l10n.priceOrderLogin,
                variant: FidjuButtonVariant.secondary,
                onPressed: () => pushLogin(context, returnTo: priceRoutePath),
              ),
              PromoNotice.tooManyAttempts when !sending => FidjuButton(
                key: const ValueKey<String>('promo-continue-without'),
                label: l10n.promoContinueWithout,
                variant: FidjuButtonVariant.secondary,
                onPressed: _continueWithoutCode,
              ),
              _ => null,
            },
          ),
        ],
      ],
    );
  }
}

/// Refus après trop d'essais, avec le délai arrondi à la minute supérieure quand
/// le cœur le donne.
String _tooManyAttempts(AppLocalizations l10n, Duration? wait) {
  if (wait == null || wait <= Duration.zero) return l10n.promoTooManyAttempts;
  return l10n.promoTooManyAttemptsWait((wait.inSeconds / 60).ceil().clamp(1, 1 << 31));
}

/// Ligne « Ajouter un code promo ».
class _AddLine extends StatelessWidget {
  const _AddLine({required this.onTap});

  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return Semantics(
      button: true,
      enabled: onTap != null,
      label: l10n.promoAdd,
      excludeSemantics: true,
      onTap: onTap,
      child: Material(
        type: MaterialType.transparency,
        child: InkWell(
          onTap: onTap,
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 48),
            child: Row(
              children: <Widget>[
                const Icon(Icons.sell_outlined, color: FidjuColors.black),
                const SizedBox(width: FidjuSpacing.md),
                Expanded(child: Text(l10n.promoAdd, style: text.labelLarge)),
                const Icon(Icons.add, color: FidjuColors.black),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Code accepté : le code, la réduction et « Retirer ».
class _Applied extends StatelessWidget {
  const _Applied({required this.estimate, required this.onRemove});

  final PriceEstimate estimate;
  final VoidCallback? onRemove;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextStyle green = FidjuTypography.of(context).labelLarge!.copyWith(
      color: FidjuColors.green,
    );
    return DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.greenLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Semantics(
              liveRegion: true,
              child: Row(
                children: <Widget>[
                  const ExcludeSemantics(
                    child: Icon(Icons.sell_outlined, color: FidjuColors.green),
                  ),
                  const SizedBox(width: FidjuSpacing.md),
                  // Sur deux lignes avec un long code ou un grand texte.
                  Expanded(
                    child: Wrap(
                      alignment: WrapAlignment.spaceBetween,
                      spacing: FidjuSpacing.md,
                      children: <Widget>[
                        Text(l10n.promoApplied(estimate.promoCode ?? ''), style: green),
                        Text(
                          l10n.promoDiscount(formatXofNumber(estimate.discountXof)),
                          style: green,
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
            if (onRemove != null)
              Align(
                alignment: AlignmentDirectional.centerEnd,
                child: IntrinsicWidth(
                  child: FidjuButton(
                    key: const ValueKey<String>('promo-remove'),
                    label: l10n.promoRemove,
                    variant: FidjuButtonVariant.link,
                    onPressed: onRemove,
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

/// Refus ou information sur le code, en avertissement jaune clair (le rouge reste
/// à l'alerte), avec une action éventuelle.
class _Notice extends StatelessWidget {
  const _Notice({required this.icon, required this.text, this.action});

  final IconData icon;
  final String text;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    final Widget? button = action;
    return DecoratedBox(
      key: const ValueKey<String>('promo-notice'),
      decoration: BoxDecoration(
        color: FidjuColors.yellowLight,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
        border: Border.all(color: FidjuColors.yellow, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            _Message(icon: icon, text: text),
            if (button != null) ...<Widget>[const SizedBox(height: FidjuSpacing.sm), button],
          ],
        ),
      ),
    );
  }
}

/// Pictogramme et texte, annoncés à leur apparition.
class _Message extends StatelessWidget {
  const _Message({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        ExcludeSemantics(child: Icon(icon, color: FidjuColors.black)),
        const SizedBox(width: FidjuSpacing.md),
        Expanded(child: Text(text, style: FidjuTypography.of(context).bodyMedium)),
      ],
    ),
  );
}

/// Rappel de la réduction et du montant dû au-dessus de « Commander ».
class PromoDueRecap extends StatelessWidget {
  /// Crée le rappel.
  const PromoDueRecap({super.key, required this.estimate});

  /// Estimation qui porte le code.
  final PriceEstimate estimate;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    return MergeSemantics(
      child: Wrap(
        key: const ValueKey<String>('promo-recap'),
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: FidjuSpacing.md,
        children: <Widget>[
          Text(
            l10n.promoRecapDiscount(formatXofNumber(estimate.discountXof)),
            style: text.labelLarge!.copyWith(color: FidjuColors.green),
          ),
          Text(
            l10n.promoRecapDue(formatXofNumber(estimate.amountDueXof)),
            style: text.titleLarge,
          ),
        ],
      ),
    );
  }
}
