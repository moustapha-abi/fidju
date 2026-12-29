import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../auth/return_location.dart';
import '../ride/order/order_controller.dart';
import '../ride/tracking/tracking_route.dart';
import 'account_deletion_controller.dart';
import 'account_deletion_state.dart';
import 'account_gateway.dart';
import 'account_routes.dart';

/// État du réseau pendant que la confirmation est ouverte. Illisible : on ne bloque pas.
final accountOnlineProvider = StreamProvider.autoDispose<bool>((Ref ref) async* {
  final NetworkStatus network = ref.watch(networkStatusProvider);
  bool online;
  try {
    online = await network.isOnline;
  } on Object {
    online = true;
  }
  yield online;
  yield* network.onlineChanges;
});

/// Durées de la confirmation, lues à son ouverture.
final accountDeletionTermsProvider = FutureProvider.autoDispose<DeletionTerms>(
  (Ref ref) => ref.watch(accountGatewayProvider).terms(),
);

/// Hauteur minimale de la zone d'information au-dessus des boutons fixés ; en dessous (texte très
/// agrandi), tout l'écran défile (maquette, proposition 78).
const double _minimumScrollHeight = 200;

/// Durée de conservation : en années quand elle tombe juste, sinon en mois.
String retentionText(AppLocalizations l10n, int months) => months % 12 == 0
    ? l10n.accountDeleteYears(months ~/ 12)
    : l10n.accountDeleteMonths(months);

/// Confirmation de la suppression du compte, refus et résultat (L1-ACC-03, maquettes
/// `p_sup_confirmer`, `p_sup_course`, `p_sup_impaye` et `p_sup_fait`). Le rouge ne sert qu'aux
/// erreurs.
class AccountDeletionScreen extends ConsumerWidget {
  const AccountDeletionScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final DeletionState state = ref.watch(accountDeletionProvider);
    final bool online = ref.watch(accountOnlineProvider).value ?? true;
    // Au retour du réseau, les durées qui manquent sont relues.
    ref.listen<AsyncValue<bool>>(accountOnlineProvider, (
      AsyncValue<bool>? previous,
      AsyncValue<bool> next,
    ) {
      if (previous?.value == false &&
          next.value == true &&
          (ref.read(accountDeletionTermsProvider).value?.isEmpty ?? false)) {
        ref.invalidate(accountDeletionTermsProvider);
      }
    });

    void toLogin() => context.go(loginLocationFor('/'));
    void toAccount() => context.canPop() ? context.pop() : context.go(accountRoutePath);

    final Widget body = switch (state.phase) {
      DeletionPhase.done => _Result(
        key: const ValueKey<String>('account-deleted'),
        icon: Icons.check,
        iconColor: FidjuColors.green,
        background: FidjuColors.greenLight,
        title: l10n.accountDeletedTitle,
        paragraphs: <String>[
          switch (state.delayDays) {
            final int days? => l10n.accountDeletedWithin(l10n.accountDeleteDays(days)),
            null => l10n.accountDeletedNoDelay,
          },
          l10n.accountDeleteKeptReceipts,
        ],
        primaryKey: 'account-deletion-login',
        primaryLabel: l10n.accountDeletedLogin,
        onPrimary: toLogin,
      ),
      DeletionPhase.rideInProgress || DeletionPhase.rideUnpaid => _refusal(
        context,
        ref,
        l10n,
        unpaid: state.phase == DeletionPhase.rideUnpaid,
        online: online,
        onBack: toAccount,
      ),
      DeletionPhase.closed => const SizedBox.shrink(),
      DeletionPhase.confirming || DeletionPhase.sending || DeletionPhase.wiping => _Confirmation(
        state: state,
        online: online,
        terms: ref.watch(accountDeletionTermsProvider).value ?? const DeletionTerms(),
        onConfirm: () => unawaited(ref.read(accountDeletionProvider.notifier).confirm()),
        onBack: toAccount,
      ),
    };

    final bool busy =
        state.phase == DeletionPhase.sending || state.phase == DeletionPhase.wiping;
    final bool done = state.phase == DeletionPhase.done;
    // Pendant l'envoi, le geste « retour » ne ferme rien ; après la suppression, il mène à la
    // connexion, jamais au compte supprimé.
    return PopScope(
      canPop: !busy && !done,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (!didPop && done) toLogin();
      },
      child: Scaffold(
        backgroundColor: FidjuColors.white,
        body: SafeArea(child: body),
      ),
    );
  }

  Widget _refusal(
    BuildContext context,
    WidgetRef ref,
    AppLocalizations l10n, {
    required bool unpaid,
    required bool online,
    required VoidCallback onBack,
  }) => _Result(
    key: ValueKey<String>(unpaid ? 'account-deletion-unpaid' : 'account-deletion-ride'),
    icon: unpaid ? Icons.account_balance_wallet_outlined : Icons.electric_rickshaw_outlined,
    iconColor: FidjuColors.black,
    background: FidjuColors.yellowLight,
    border: FidjuColors.yellow,
    banner: online ? null : l10n.accountDeleteOffline,
    title: unpaid ? l10n.accountDeleteUnpaidTitle : l10n.accountDeleteRideTitle,
    paragraphs: <String>[
      unpaid ? l10n.accountDeleteUnpaidText : l10n.accountDeleteRideText,
      l10n.accountDeleteStillActive,
    ],
    primaryKey: 'account-deletion-view-ride',
    primaryLabel: unpaid ? l10n.accountDeleteUnpaidView : l10n.accountDeleteRideView,
    onPrimary: () => unawaited(_openRide(context, ref)),
    secondaryLabel: l10n.accountDeleteBackToAccount,
    onSecondary: onBack,
  );

  /// Ouvre le suivi de la course ouverte ; sans course lue (réseau, course plus ancienne que la
  /// reprise), revient à l'accueil.
  Future<void> _openRide(BuildContext context, WidgetRef ref) async {
    final GoRouter router = GoRouter.of(context);
    final OrderController order = ref.read(orderProvider.notifier);
    final bool tracked = ref.read(orderProvider).phase == OrderPhase.placed;
    final bool found = tracked || await order.reopenOpenRide();
    router.go(found ? trackingRoutePath : '/');
  }
}

/// Ce qui est supprimé, ce qui est gardé, délai, caractère définitif ; puis message d'état et
/// boutons, fixés sous la zone qui défile.
class _Confirmation extends StatelessWidget {
  const _Confirmation({
    required this.state,
    required this.online,
    required this.terms,
    required this.onConfirm,
    required this.onBack,
  });

  final DeletionState state;
  final bool online;
  final DeletionTerms terms;
  final VoidCallback onConfirm;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final bool sending = state.phase != DeletionPhase.confirming;
    final bool retry = state.failed || state.doubt;
    final int? months = terms.retentionMonths;
    final int? days = terms.processingDelayDays;

    Widget heading(String label) => Padding(
      padding: const EdgeInsets.only(top: FidjuSpacing.lg, bottom: FidjuSpacing.sm),
      child: Semantics(
        header: true,
        child: Text(label, style: text.bodyLarge?.copyWith(fontWeight: FontWeight.w700)),
      ),
    );

    final Widget content = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Semantics(
          header: true,
          child: Text(l10n.accountDeleteTitle, style: text.headlineLarge),
        ),
        heading(l10n.accountDeleteRemovedTitle),
        _Line(Icons.phone_outlined, l10n.accountDeleteRemovedPhone),
        _Line(Icons.person_outline, l10n.accountDeleteRemovedName),
        _Line(Icons.format_list_bulleted, l10n.accountDeleteRemovedRides),
        heading(l10n.accountDeleteKeptTitle),
        _Line(
          Icons.account_balance_wallet_outlined,
          months == null
              ? l10n.accountDeleteKeptReceipts
              : l10n.accountDeleteKeptReceiptsFor(retentionText(l10n, months)),
        ),
        const Divider(height: FidjuSpacing.xl, color: FidjuColors.gray200),
        _Line(
          Icons.schedule,
          // Un délai nul ne s'écrit pas « sous 0 jour ».
          days == null || days == 0
              ? l10n.accountDeleteDelayUnknown
              : l10n.accountDeleteDelayWithin(l10n.accountDeleteDays(days)),
        ),
        _Line(Icons.warning_amber_outlined, l10n.accountDeleteFinal, strong: true),
      ],
    );

    final Widget? message;
    final String? messageText;
    if (sending) {
      messageText = l10n.accountDeleteSending;
      message = _Sending(message: messageText);
    } else if (!online) {
      messageText = state.doubt ? l10n.accountDeleteUncertainOffline : l10n.accountDeleteOffline;
      message = OfflineBanner(message: messageText);
    } else if (state.failed) {
      messageText = state.doubt ? l10n.accountDeleteErrorDoubt : l10n.accountDeleteError;
      message = StatusBanner(message: messageText, variant: StatusBannerVariant.error);
    } else if (state.doubt) {
      messageText = l10n.accountDeleteUncertain;
      message = StatusBanner(message: messageText, variant: StatusBannerVariant.error);
    } else {
      messageText = null;
      message = null;
    }

    final Widget footer = Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (message != null) ...<Widget>[
          KeyedSubtree(key: const ValueKey<String>('account-deletion-status'), child: message),
          const SizedBox(height: FidjuSpacing.smPlus),
        ],
        _ActionButton(
          key: const ValueKey<String>('account-deletion-confirm'),
          label: retry ? l10n.accountDeleteRetry : l10n.accountDeleteConfirm,
          icon: retry ? Icons.refresh : Icons.delete_outline,
          dark: true,
          onPressed: sending || !online ? null : onConfirm,
        ),
        const SizedBox(height: FidjuSpacing.lg),
        _ActionButton(
          key: const ValueKey<String>('account-deletion-cancel'),
          // Après une réponse non reçue, la demande a pu aboutir : plus d'« Annuler ».
          label: state.doubt ? l10n.accountDeleteBackToAccount : l10n.accountDeleteCancel,
          dark: false,
          onPressed: sending ? null : onBack,
        ),
      ],
    );

    return _PinnedFooter(content: content, footer: footer, message: messageText);
  }
}

/// Contenu qui défile au-dessus d'un pied fixe ; quand le pied laisse moins de
/// [_minimumScrollHeight] au contenu, tout défile ensemble. Dans ce cas, un [message] qui apparaît
/// ou change est amené à l'écran avec les boutons.
class _PinnedFooter extends StatefulWidget {
  const _PinnedFooter({required this.content, required this.footer, required this.message});

  final Widget content;
  final Widget footer;

  /// Texte du message d'état affiché dans le pied, `null` s'il n'y en a pas.
  final String? message;

  @override
  State<_PinnedFooter> createState() => _PinnedFooterState();
}

class _PinnedFooterState extends State<_PinnedFooter> {
  static const EdgeInsets _contentPadding = EdgeInsets.fromLTRB(
    FidjuSpacing.xl,
    FidjuSpacing.xl,
    FidjuSpacing.xl,
    FidjuSpacing.xl,
  );
  static const EdgeInsets _footerPadding = EdgeInsets.fromLTRB(
    FidjuSpacing.xl,
    0,
    FidjuSpacing.xl,
    FidjuSpacing.lg,
  );

  final GlobalKey _footer = GlobalKey();
  final ScrollController _controller = ScrollController();
  double _footerHeight = 0;
  bool _more = false;
  bool _allScrolls = false;
  double _viewport = 0;

  /// Un message vient d'apparaître ou de changer : à montrer une fois la mise en page stable.
  late bool _reveal = widget.message != null;

  @override
  void didUpdateWidget(_PinnedFooter oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.message != oldWidget.message) _reveal = widget.message != null;
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _measure() {
    if (!mounted) return;
    final double height = _footer.currentContext?.size?.height ?? _footerHeight;
    final bool more =
        _controller.hasClients &&
        _controller.position.pixels < _controller.position.maxScrollExtent - 1;
    if (height != _footerHeight || more != _more) {
      setState(() {
        _footerHeight = height;
        _more = more;
      });
      return;
    }
    final BuildContext? footer = _footer.currentContext;
    if (!_reveal || footer == null) return;
    _reveal = false;
    // Pied fixe : message et boutons sont déjà à l'écran. Sinon, on y défile ; s'il est plus haut
    // que l'écran, le message passe d'abord.
    if (_allScrolls) {
      unawaited(Scrollable.ensureVisible(footer, alignment: height <= _viewport ? 1 : 0));
    }
  }

  @override
  Widget build(BuildContext context) {
    WidgetsBinding.instance.addPostFrameCallback((Duration _) => _measure());
    final Widget footer = Padding(key: _footer, padding: _footerPadding, child: widget.footer);
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) {
        final bool allScrolls = constraints.maxHeight - _footerHeight < _minimumScrollHeight;
        _allScrolls = allScrolls;
        _viewport = constraints.maxHeight;
        final Widget scroll = NotificationListener<ScrollNotification>(
          onNotification: (ScrollNotification _) {
            _measure();
            return false;
          },
          child: SingleChildScrollView(
            key: const ValueKey<String>('account-deletion-scroll'),
            controller: _controller,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Padding(padding: _contentPadding, child: widget.content),
                if (allScrolls) footer,
              ],
            ),
          ),
        );
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            Expanded(
              child: Stack(
                fit: StackFit.expand,
                children: <Widget>[scroll, if (_more) const _ScrollHint()],
              ),
            ),
            // Borné à la hauteur de l'écran : le pied peut grandir (message d'état) avant que sa
            // nouvelle hauteur soit mesurée.
            if (!allScrolls)
              ConstrainedBox(
                constraints: BoxConstraints(maxHeight: constraints.maxHeight),
                child: SingleChildScrollView(child: footer),
              ),
          ],
        );
      },
    );
  }
}

/// Indice de défilement de la charte : dégradé et flèche, sans toucher ni lecture d'écran.
class _ScrollHint extends StatelessWidget {
  const _ScrollHint();

  @override
  Widget build(BuildContext context) => const Positioned(
    left: 0,
    right: 0,
    bottom: 0,
    height: 24,
    child: IgnorePointer(
      child: ExcludeSemantics(
        child: DecoratedBox(
          key: ValueKey<String>('account-deletion-scroll-hint'),
          decoration: BoxDecoration(
            gradient: LinearGradient(
              begin: Alignment.topCenter,
              end: Alignment.bottomCenter,
              colors: <Color>[Color(0x00FFFFFF), FidjuColors.white],
            ),
          ),
          child: Align(
            alignment: Alignment.bottomCenter,
            child: Icon(Icons.keyboard_arrow_down, size: 24, color: FidjuColors.black),
          ),
        ),
      ),
    ),
  );
}

class _Line extends StatelessWidget {
  const _Line(this.icon, this.label, {this.strong = false});

  final IconData icon;
  final String label;
  final bool strong;

  @override
  Widget build(BuildContext context) {
    final TextStyle? style = FidjuTypography.of(context).bodyLarge;
    return Padding(
      padding: const EdgeInsets.only(bottom: FidjuSpacing.sm),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          ExcludeSemantics(child: Icon(icon, size: 22, color: FidjuColors.black)),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(
            child: Text(
              label,
              style: strong ? style?.copyWith(fontWeight: FontWeight.w700) : style,
            ),
          ),
        ],
      ),
    );
  }
}

/// « Suppression en cours… » : anneau jaune sur disque noir (charte, section 8).
class _Sending extends StatelessWidget {
  const _Sending({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Container(
      padding: const EdgeInsets.all(FidjuSpacing.lg),
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Row(
        children: <Widget>[
          ExcludeSemantics(
            child: Container(
              padding: const EdgeInsets.all(FidjuSpacing.xs),
              decoration: const BoxDecoration(color: FidjuColors.black, shape: BoxShape.circle),
              child: const SizedBox.square(
                dimension: 20,
                child: CircularProgressIndicator(
                  color: FidjuColors.yellow,
                  backgroundColor: FidjuColors.black,
                  strokeWidth: 3,
                ),
              ),
            ),
          ),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(child: Text(message, style: FidjuTypography.of(context).bodyLarge)),
        ],
      ),
    ),
  );
}

/// Bouton noir (envoi définitif) ou blanc à contour ; inactif en gris, la raison étant écrite
/// au-dessus.
class _ActionButton extends StatelessWidget {
  const _ActionButton({
    super.key,
    required this.label,
    required this.dark,
    required this.onPressed,
    this.icon,
  });

  final String label;
  final bool dark;
  final IconData? icon;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final bool enabled = onPressed != null;
    final Color foreground = !enabled
        ? FidjuColors.gray600
        : (dark ? FidjuColors.white : FidjuColors.black);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll(Size(48, FidjuMetrics.buttonHeight(context))),
        padding: const WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.lg, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll(
          !enabled ? FidjuColors.gray200 : (dark ? FidjuColors.black : FidjuColors.white),
        ),
        foregroundColor: WidgetStatePropertyAll(foreground),
        side: WidgetStatePropertyAll(
          enabled && !dark
              ? const BorderSide(color: FidjuColors.black, width: 2)
              : BorderSide.none,
        ),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: <Widget>[
          if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: 24, color: foreground)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(
            child: Text(
              label,
              textAlign: TextAlign.center,
              style: FidjuTypography.of(context).labelLarge?.copyWith(
                color: foreground,
                fontWeight: FontWeight.w700,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Écran centré d'un résultat : pastille, titre, textes, un ou deux boutons.
class _Result extends StatelessWidget {
  const _Result({
    super.key,
    required this.icon,
    required this.iconColor,
    required this.background,
    required this.title,
    required this.paragraphs,
    required this.primaryKey,
    required this.primaryLabel,
    required this.onPrimary,
    this.border,
    this.banner,
    this.secondaryLabel,
    this.onSecondary,
  });

  final IconData icon;
  final Color iconColor;
  final Color background;
  final Color? border;
  final String? banner;
  final String title;
  final List<String> paragraphs;
  final String primaryKey;
  final String primaryLabel;
  final VoidCallback onPrimary;
  final String? secondaryLabel;
  final VoidCallback? onSecondary;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Center(
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            if (banner != null) ...<Widget>[
              OfflineBanner(message: banner!),
              const SizedBox(height: FidjuSpacing.lg),
            ],
            Center(
              child: ExcludeSemantics(
                child: Container(
                  width: 64,
                  height: 64,
                  decoration: BoxDecoration(
                    color: background,
                    shape: BoxShape.circle,
                    border: border == null ? null : Border.all(color: border!, width: 2),
                  ),
                  child: Icon(icon, color: iconColor, size: 32),
                ),
              ),
            ),
            const SizedBox(height: FidjuSpacing.lg),
            Semantics(
              header: true,
              liveRegion: true,
              child: Text(title, textAlign: TextAlign.center, style: text.headlineLarge),
            ),
            for (final String paragraph in paragraphs) ...<Widget>[
              const SizedBox(height: FidjuSpacing.md),
              Text(paragraph, textAlign: TextAlign.center, style: text.bodyLarge),
            ],
            const SizedBox(height: FidjuSpacing.xl),
            FidjuButton(
              key: ValueKey<String>(primaryKey),
              label: primaryLabel,
              onPressed: onPrimary,
            ),
            if (secondaryLabel != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.lg),
              FidjuButton(
                key: const ValueKey<String>('account-deletion-back'),
                label: secondaryLabel!,
                variant: FidjuButtonVariant.secondary,
                onPressed: onSecondary,
              ),
            ],
          ],
        ),
      ),
    );
  }
}
