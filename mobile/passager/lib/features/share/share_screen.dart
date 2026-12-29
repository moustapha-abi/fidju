import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../l10n/generated/app_localizations.dart';
import '../ride/tracking/ride_tracking.dart';
import '../ride/tracking/tracking_route.dart';
import 'share_controller.dart';
import 'share_state.dart';

/// Au-delà de cette taille de texte, tout l'écran défile et l'indicatif passe au-dessus du
/// numéro (charte, « Partage du trajet »).
const double _largeTextScale = 1.3;

/// Part maximale de la hauteur réservée à la ligne de raison et aux boutons.
const double _footerMaxShare = 0.6;

bool _isLargeText(BuildContext context) =>
    MediaQuery.textScalerOf(context).scale(10) / 10 > _largeTextScale;

/// « Partager mon trajet » (maquettes `pt_choix`, `pt_prepare`, `pt_numero`, `pt_envoye`,
/// `pt_sans_sms` et `pt_inactive`, proposition 75). Ne fait aucun appel réseau : tout passe par
/// [ShareController].
class ShareScreen extends ConsumerStatefulWidget {
  const ShareScreen({super.key});

  @override
  ConsumerState<ShareScreen> createState() => _ShareScreenState();
}

class _ShareScreenState extends ConsumerState<ShareScreen> {
  late final ShareController _controller;
  late final TextEditingController _phone;
  bool _closing = false;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(shareControllerProvider.notifier);
    _phone = TextEditingController(text: ref.read(shareControllerProvider).phone);
  }

  @override
  void dispose() {
    _controller.leave();
    _phone.dispose();
    super.dispose();
  }

  void _close() {
    if (_closing || !mounted) return;
    _closing = true;
    final GoRouter? router = GoRouter.maybeOf(context);
    if (router == null) return;
    if (router.canPop()) {
      router.pop();
    } else {
      router.go(trackingRoutePath);
    }
  }

  /// « Voir ma course » : retour au suivi, qui relit la course.
  void _seeRide() {
    unawaited(ref.read(rideTrackingProvider.notifier).refresh());
    _close();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final ShareState state = ref.watch(shareControllerProvider);
    ref.listen<ShareState>(shareControllerProvider, (ShareState? previous, ShareState next) {
      // Saisie effacée par le contrôleur (retour au choix) : le champ suit.
      if (next.phone != _phone.text) _phone.text = next.phone;
      if (next.rideId == null && previous?.rideId != null) _close();
    });
    if (state.rideId == null) {
      WidgetsBinding.instance.addPostFrameCallback((Duration _) => _close());
      return const Scaffold(backgroundColor: FidjuColors.white);
    }
    return PopScope(
      // Pendant l'envoi, le passager ne quitte pas sans savoir ; depuis le numéro, « retour »
      // revient au choix.
      canPop: !state.sending && !state.preparing && state.step != ShareStep.number,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (!didPop) _controller.showChoice();
      },
      child: Scaffold(
        backgroundColor: FidjuColors.white,
        body: SafeArea(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              if (state.offline)
                Padding(
                  padding: const EdgeInsets.fromLTRB(
                    FidjuSpacing.xl,
                    FidjuSpacing.sm,
                    FidjuSpacing.xl,
                    0,
                  ),
                  child: OfflineBanner(
                    key: const ValueKey<String>('share-offline'),
                    message: l10n.shareOfflineBanner,
                  ),
                ),
              Expanded(
                child: switch (state.step) {
                  ShareStep.choice => _choice(context, l10n, state),
                  ShareStep.number => _number(context, l10n, state),
                  ShareStep.sent => _sent(context, l10n, state),
                  ShareStep.notSent => _Result(
                    key: const ValueKey<String>('share-not-sent'),
                    icon: Icons.error_outline,
                    background: FidjuColors.redLight,
                    foreground: FidjuColors.red,
                    title: l10n.shareNotSentTitle,
                    paragraphs: <String>[l10n.shareNotSentText],
                    action: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: <Widget>[
                        if (state.offline) ...<Widget>[
                          _StatusLine(icon: Icons.wifi_off_outlined, message: l10n.shareOffline),
                          const SizedBox(height: FidjuSpacing.smPlus),
                        ],
                        _withApp(l10n, state, primary: true),
                        const SizedBox(height: FidjuSpacing.smPlus),
                        _backToTracking(l10n, primary: false),
                      ],
                    ),
                  ),
                  ShareStep.inactive => _Result(
                    key: const ValueKey<String>('share-inactive'),
                    icon: Icons.info_outline,
                    background: FidjuColors.gray200,
                    foreground: FidjuColors.black,
                    title: l10n.shareInactiveTitle,
                    paragraphs: <String>[
                      state.doubt ? l10n.shareInactiveDoubt : l10n.shareInactiveText,
                    ],
                    action: _Button(
                      key: const ValueKey<String>('share-see-ride'),
                      label: l10n.shareSeeRide,
                      primary: true,
                      onPressed: _seeRide,
                    ),
                  ),
                },
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _backToTracking(AppLocalizations l10n, {required bool primary, bool enabled = true}) =>
      _Button(
        key: const ValueKey<String>('share-back-to-tracking'),
        label: l10n.shareBackToTracking,
        primary: primary,
        onPressed: enabled ? _close : null,
      );

  /// « Partager avec une application ». Le [Builder] donne la place du bouton, où la feuille de
  /// partage s'ancre sur tablette iOS.
  Widget _withApp(AppLocalizations l10n, ShareState state, {required bool primary}) => Builder(
    builder: (BuildContext context) => _Button(
      key: const ValueKey<String>('share-with-app'),
      label: l10n.shareWithApp,
      icon: Icons.share_outlined,
      primary: primary,
      onPressed: state.canShareWithApp
          ? () {
              final RenderObject? box = context.findRenderObject();
              unawaited(
                _controller.shareWithApp(
                  message: l10n.shareMessage,
                  origin: box is RenderBox ? box.localToGlobal(Offset.zero) & box.size : null,
                ),
              );
            }
          : null,
    ),
  );

  /// Ligne d'état de l'écran du choix, au-dessus des deux boutons.
  Widget? _choiceReason(AppLocalizations l10n, ShareState state) {
    if (state.preparing) return _StatusLine(busy: true, message: l10n.shareLinkPreparing);
    if (state.offline) {
      return _StatusLine(
        icon: Icons.wifi_off_outlined,
        message: state.doubt ? l10n.shareDoubtOffline : l10n.shareOffline,
      );
    }
    return switch (state.failure) {
      ShareFailure.rateLimited => _StatusLine(
        icon: Icons.hourglass_empty,
        message: l10n.shareRateLimited,
      ),
      ShareFailure.error => _StatusLine(
        icon: Icons.error_outline,
        error: true,
        message: l10n.shareLinkFailed,
      ),
      _ => null,
    };
  }

  Widget _choice(BuildContext context, AppLocalizations l10n, ShareState state) {
    final TextTheme text = FidjuTypography.of(context);
    Widget line(IconData icon, String label, {bool bold = false}) => Padding(
      padding: const EdgeInsets.only(top: FidjuSpacing.sm),
      child: Row(
        children: <Widget>[
          ExcludeSemantics(child: Icon(icon, size: 22)),
          const SizedBox(width: FidjuSpacing.md),
          Expanded(
            child: Text(
              label,
              style: text.bodyLarge!.copyWith(fontWeight: bold ? FontWeight.w700 : null),
            ),
          ),
        ],
      ),
    );
    final Widget? reason = _choiceReason(l10n, state);
    final bool blocked =
        state.offline || state.preparing || state.failure == ShareFailure.rateLimited;
    return _Page(
      key: const ValueKey<String>('share-page-choice'),
      back: _BackPill(onPressed: state.preparing ? null : _close),
      title: l10n.shareTitle,
      footer: <Widget>[
        if (reason != null) ...<Widget>[reason, const SizedBox(height: FidjuSpacing.smPlus)],
        _Button(
          key: const ValueKey<String>('share-by-sms'),
          label: l10n.shareBySms,
          icon: Icons.sms_outlined,
          primary: true,
          onPressed: blocked ? null : _controller.showNumber,
        ),
        const SizedBox(height: FidjuSpacing.smPlus),
        _withApp(l10n, state, primary: false),
      ],
      children: <Widget>[
        DecoratedBox(
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
          ),
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.lg),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                Text(l10n.shareSeenTitle, style: text.bodyLarge!.copyWith(fontWeight: FontWeight.w700)),
                line(Icons.info_outline, l10n.shareSeenStatus),
                line(Icons.person_outline, l10n.shareSeenDriver),
                line(Icons.electric_rickshaw_outlined, l10n.shareSeenVehicle),
                line(Icons.location_on_outlined, l10n.shareSeenPosition),
                const Divider(height: FidjuSpacing.xl, color: FidjuColors.gray200),
                line(Icons.verified_user_outlined, l10n.shareNoPhone, bold: true),
                line(Icons.share_outlined, l10n.shareAnyoneWithLink),
              ],
            ),
          ),
        ),
        const SizedBox(height: FidjuSpacing.md),
        Text(l10n.shareDuration, style: text.bodyMedium!.copyWith(color: FidjuColors.gray600)),
      ],
    );
  }

  /// Ligne de raison au-dessus du bouton, ou `null` (l'erreur de saisie est sous le champ).
  Widget? _reason(AppLocalizations l10n, ShareState state) {
    if (state.sending) return _StatusLine(busy: true, message: l10n.shareSending);
    if (state.offline) {
      return _StatusLine(
        icon: Icons.wifi_off_outlined,
        message: state.doubt ? l10n.shareDoubtOffline : l10n.shareOffline,
      );
    }
    final ShareFailure? failure = state.failure;
    if (failure == ShareFailure.rateLimited) {
      return _StatusLine(
        icon: Icons.hourglass_empty,
        message: state.doubt ? l10n.shareDoubtRateLimited : l10n.shareRateLimited,
      );
    }
    if (state.doubt) {
      return _StatusLine(
        icon: Icons.error_outline,
        message: failure == ShareFailure.error ? l10n.shareDoubtRetryFailed : l10n.shareDoubt,
      );
    }
    if (failure == ShareFailure.invalidPhone) return null;
    if (failure == ShareFailure.error) {
      return _StatusLine(icon: Icons.error_outline, error: true, message: l10n.shareSmsFailed);
    }
    final bool complete = state.normalizedPhone != null;
    return _StatusLine(
      icon: complete ? Icons.check : Icons.info_outline,
      message: complete ? l10n.shareNumberReady : l10n.shareNumberEmpty,
    );
  }

  Widget _number(BuildContext context, AppLocalizations l10n, ShareState state) {
    final TextTheme text = FidjuTypography.of(context);
    final bool large = _isLargeText(context);
    final bool invalid = state.failure == ShareFailure.invalidPhone;
    final Widget? reason = _reason(l10n, state);
    final Widget prefix = Text(
      l10n.sharePhonePrefix,
      style: text.bodyLarge!.copyWith(fontSize: 20, fontWeight: FontWeight.w700),
    );
    OutlineInputBorder border(Color color) => OutlineInputBorder(
      borderRadius: BorderRadius.circular(FidjuRadii.field),
      borderSide: BorderSide(color: color, width: 2),
    );
    return _Page(
      key: const ValueKey<String>('share-page-number'),
      back: _BackPill(onPressed: state.sending ? null : _controller.showChoice),
      title: l10n.shareSmsTitle,
      footer: <Widget>[
        if (reason != null) ...<Widget>[reason, const SizedBox(height: FidjuSpacing.smPlus)],
        _Button(
          key: const ValueKey<String>('share-send'),
          label:
              state.doubt ||
                  state.failure == ShareFailure.error ||
                  state.failure == ShareFailure.rateLimited
              ? l10n.shareRetry
              : l10n.shareSend,
          primary: true,
          onPressed: state.canSend
              ? () {
                  FocusManager.instance.primaryFocus?.unfocus();
                  unawaited(_controller.send());
                }
              : null,
        ),
        const SizedBox(height: FidjuSpacing.smPlus),
        _backToTracking(l10n, primary: false, enabled: !state.sending),
      ],
      children: <Widget>[
        ExcludeSemantics(child: Text(l10n.shareNumberLabel, style: text.labelMedium)),
        const SizedBox(height: FidjuSpacing.sm),
        if (large) ...<Widget>[prefix, const SizedBox(height: FidjuSpacing.xs)],
        Semantics(
          label: l10n.shareNumberLabel,
          child: TextField(
            key: const ValueKey<String>('share-phone'),
            controller: _phone,
            readOnly: state.phoneLocked,
            onChanged: _controller.setPhone,
            onSubmitted: (String _) => _controller.checkPhone(),
            keyboardType: TextInputType.phone,
            textInputAction: TextInputAction.done,
            autocorrect: false,
            enableSuggestions: false,
            enableIMEPersonalizedLearning: false,
            style: text.bodyLarge!.copyWith(fontSize: 20, fontWeight: FontWeight.w600),
            decoration: InputDecoration(
              filled: true,
              fillColor: FidjuColors.gray50,
              contentPadding: const EdgeInsets.all(FidjuSpacing.lg),
              hintText: l10n.shareNumberHint,
              hintStyle: text.bodyLarge!.copyWith(fontSize: 20, color: FidjuColors.gray600),
              prefixIcon: large
                  ? null
                  // Une rangée centre le préfixe sur la hauteur du champ.
                  : Row(
                      mainAxisSize: MainAxisSize.min,
                      children: <Widget>[
                        const SizedBox(width: FidjuSpacing.lg),
                        prefix,
                        const SizedBox(width: FidjuSpacing.lg),
                      ],
                    ),
              prefixIconConstraints: const BoxConstraints(minWidth: 48, minHeight: 48),
              enabledBorder: border(invalid ? FidjuColors.red : FidjuColors.gray600),
              focusedBorder: border(invalid ? FidjuColors.red : FidjuColors.black),
            ),
          ),
        ),
        if (invalid) ...<Widget>[
          const SizedBox(height: FidjuSpacing.sm),
          Semantics(
            key: const ValueKey<String>('share-phone-error'),
            liveRegion: true,
            container: true,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                const ExcludeSemantics(
                  child: Icon(Icons.error_outline, size: 20, color: FidjuColors.red),
                ),
                const SizedBox(width: FidjuSpacing.sm),
                Expanded(
                  child: Text(
                    l10n.shareNumberInvalid,
                    style: text.bodyMedium!.copyWith(color: FidjuColors.red),
                  ),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: FidjuSpacing.sm),
        Text(
          l10n.shareNumberNotKept,
          style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        Text(l10n.shareSmsPreviewTitle, style: text.labelMedium),
        const SizedBox(height: FidjuSpacing.sm),
        DecoratedBox(
          decoration: BoxDecoration(
            color: FidjuColors.gray50,
            borderRadius: BorderRadius.circular(FidjuRadii.card),
          ),
          child: Padding(
            padding: const EdgeInsets.all(FidjuSpacing.mdPlus),
            child: Text(l10n.shareSmsPreview, style: text.bodyMedium),
          ),
        ),
      ],
    );
  }

  Widget _sent(BuildContext context, AppLocalizations l10n, ShareState state) => _Result(
    key: const ValueKey<String>('share-sent'),
    icon: Icons.check,
    background: FidjuColors.greenLight,
    foreground: FidjuColors.green,
    title: l10n.shareSentTitle,
    paragraphs: <String>[
      l10n.shareSentText(_displayPhone(l10n, state.normalizedPhone ?? '')),
      l10n.shareSentCheck,
      l10n.shareDuration,
    ],
    action: _backToTracking(l10n, primary: true),
  );

  /// « +221 77 000 00 21 », en espaces insécables.
  static String _displayPhone(AppLocalizations l10n, String normalized) {
    if (normalized.length != 13) return normalized;
    final String digits = normalized.substring(4);
    return <String>[
      l10n.sharePhonePrefix,
      digits.substring(0, 2),
      digits.substring(2, 5),
      digits.substring(5, 7),
      digits.substring(7),
    ].join('\u00a0');
  }
}

/// Écran à corps défilant et pied fixe ; en texte très agrandi, tout défile. Chaque étape
/// donne sa propre clé, pour s'ouvrir en haut sans reprendre le défilement de la précédente.
class _Page extends StatelessWidget {
  const _Page({
    required super.key,
    required this.back,
    required this.title,
    required this.children,
    required this.footer,
  });

  final Widget back;
  final String title;
  final List<Widget> children;
  final List<Widget> footer;

  @override
  Widget build(BuildContext context) {
    final Widget body = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Align(alignment: AlignmentDirectional.centerStart, child: back),
        const SizedBox(height: FidjuSpacing.md),
        Semantics(
          header: true,
          child: Text(title, style: FidjuTypography.of(context).headlineLarge),
        ),
        const SizedBox(height: FidjuSpacing.lg),
        ...children,
      ],
    );
    final Widget bottom = Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: footer,
    );
    const EdgeInsets padding = EdgeInsets.fromLTRB(
      FidjuSpacing.xl,
      FidjuSpacing.sm,
      FidjuSpacing.xl,
      FidjuSpacing.lg,
    );
    if (_isLargeText(context)) {
      return SingleChildScrollView(
        key: const ValueKey<String>('share-scroll'),
        padding: padding,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[body, const SizedBox(height: FidjuSpacing.lg), bottom],
        ),
      );
    }
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) => Column(
        children: <Widget>[
          Expanded(
            child: SingleChildScrollView(
              key: const ValueKey<String>('share-scroll'),
              padding: padding,
              child: body,
            ),
          ),
          ConstrainedBox(
            constraints: BoxConstraints(maxHeight: constraints.maxHeight * _footerMaxShare),
            child: SingleChildScrollView(
              padding: padding.copyWith(top: 0),
              child: bottom,
            ),
          ),
        ],
      ),
    );
  }
}

/// Résultat : pastille, titre et texte centrés, un seul geste au pied.
class _Result extends StatelessWidget {
  const _Result({
    super.key,
    required this.icon,
    required this.background,
    required this.foreground,
    required this.title,
    required this.paragraphs,
    required this.action,
  });

  final IconData icon;
  final Color background;
  final Color foreground;
  final String title;
  final List<String> paragraphs;
  final Widget action;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = FidjuTypography.of(context);
    return Padding(
      padding: const EdgeInsets.fromLTRB(
        FidjuSpacing.xl,
        FidjuSpacing.sm,
        FidjuSpacing.xl,
        FidjuSpacing.lg,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Expanded(
            child: Center(
              child: SingleChildScrollView(
                child: Semantics(
                  liveRegion: true,
                  container: true,
                  child: Column(
                    children: <Widget>[
                      ExcludeSemantics(
                        child: Container(
                          width: 64,
                          height: 64,
                          decoration: BoxDecoration(color: background, shape: BoxShape.circle),
                          child: Icon(icon, size: 32, color: foreground),
                        ),
                      ),
                      const SizedBox(height: FidjuSpacing.lg),
                      Semantics(
                        header: true,
                        child: Text(title, textAlign: TextAlign.center, style: text.headlineLarge),
                      ),
                      for (final String paragraph in paragraphs) ...<Widget>[
                        const SizedBox(height: FidjuSpacing.md),
                        Text(paragraph, textAlign: TextAlign.center, style: text.bodyLarge),
                      ],
                    ],
                  ),
                ),
              ),
            ),
          ),
          const SizedBox(height: FidjuSpacing.md),
          action,
        ],
      ),
    );
  }
}

/// « Retour » : pastille blanche avec chevron, 48 dp.
class _BackPill extends StatelessWidget {
  const _BackPill({required this.onPressed});

  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) => TextButton.icon(
    key: const ValueKey<String>('share-back'),
    onPressed: onPressed,
    icon: const ExcludeSemantics(child: Icon(Icons.chevron_left)),
    label: Text(AppLocalizations.of(context).shareBack),
    style: TextButton.styleFrom(
      minimumSize: const Size(48, 48),
      backgroundColor: FidjuColors.white,
      foregroundColor: FidjuColors.black,
      disabledForegroundColor: FidjuColors.gray600,
      elevation: 2,
      shadowColor: FidjuColors.gray600,
      shape: const StadiumBorder(),
      textStyle: FidjuTypography.of(context).labelMedium!.copyWith(fontWeight: FontWeight.w700),
    ),
  );
}

/// Ligne de raison au-dessus des boutons : grise, rouge pour un échec seulement.
class _StatusLine extends StatelessWidget {
  const _StatusLine({this.icon, required this.message, this.busy = false, this.error = false});

  final IconData? icon;
  final String message;
  final bool busy;
  final bool error;

  @override
  Widget build(BuildContext context) {
    final Color foreground = error ? FidjuColors.red : FidjuColors.black;
    return Semantics(
      key: const ValueKey<String>('share-status'),
      liveRegion: true,
      container: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: error ? FidjuColors.redLight : FidjuColors.gray50,
          borderRadius: BorderRadius.circular(FidjuRadii.card),
        ),
        child: Padding(
          padding: const EdgeInsets.all(FidjuSpacing.mdPlus),
          child: Row(
            children: <Widget>[
              ExcludeSemantics(
                child: busy
                    ? Container(
                        padding: const EdgeInsets.all(FidjuSpacing.xs),
                        decoration: const BoxDecoration(
                          color: FidjuColors.black,
                          shape: BoxShape.circle,
                        ),
                        child: const SizedBox.square(
                          dimension: 20,
                          child: CircularProgressIndicator(
                            color: FidjuColors.yellow,
                            backgroundColor: FidjuColors.black,
                            strokeWidth: 3,
                          ),
                        ),
                      )
                    : Icon(icon, size: 22, color: foreground),
              ),
              const SizedBox(width: FidjuSpacing.md),
              Expanded(
                child: Text(
                  message,
                  style: FidjuTypography.of(
                    context,
                  ).bodyLarge!.copyWith(color: foreground, fontWeight: FontWeight.w500),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Bouton de 60 dp au moins : jaune (principal) ou contour noir ; gris quand il est inactif.
/// La raison de l'inactivité est dite par la ligne d'état.
class _Button extends StatelessWidget {
  const _Button({
    super.key,
    required this.label,
    required this.primary,
    required this.onPressed,
    this.icon,
  });

  final String label;
  final bool primary;
  final VoidCallback? onPressed;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    final bool enabled = onPressed != null;
    final Color foreground = enabled ? FidjuColors.black : FidjuColors.gray600;
    final TextStyle style = FidjuTypography.of(context).labelLarge!.copyWith(color: foreground);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll<Size>(
          Size(FidjuMetrics.touchTarget(context), FidjuMetrics.buttonHeight(context)),
        ),
        padding: const WidgetStatePropertyAll<EdgeInsets>(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll<Color>(
          !enabled ? FidjuColors.gray200 : (primary ? FidjuColors.yellow : FidjuColors.white),
        ),
        foregroundColor: WidgetStatePropertyAll<Color>(foreground),
        textStyle: WidgetStatePropertyAll<TextStyle>(style),
        side: WidgetStatePropertyAll<BorderSide>(
          enabled && !primary
              ? const BorderSide(color: FidjuColors.black, width: 2)
              : BorderSide.none,
        ),
        shape: WidgetStatePropertyAll<OutlinedBorder>(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(FidjuRadii.button)),
        ),
      ),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: <Widget>[
          if (icon != null) ...<Widget>[
            ExcludeSemantics(child: Icon(icon, size: 24)),
            const SizedBox(width: FidjuSpacing.sm),
          ],
          Flexible(child: Text(label, textAlign: TextAlign.center, style: style)),
        ],
      ),
    );
  }
}
