import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/generated/app_localizations.dart';
import '../alert/alert_status_strip.dart';
import '../ride/price/xof_format.dart';
import 'rate_controller.dart';
import 'rate_models.dart';
import 'rate_state.dart';

/// Part maximale de la hauteur de l'écran réservée à la ligne d'état et aux boutons : au-delà
/// (texte très agrandi), ils défilent à leur tour au lieu de déborder.
const double _footerMaxShare = 0.55;

/// Nombre d'étoiles de la note.
const int _starCount = 5;

/// Texte d'une note non confirmée selon sa cause ; sans réseau, le texte qui dit d'attendre
/// le retour du réseau.
String rateUncertainText(AppLocalizations l10n, RateDoubtCause cause, {required bool offline}) {
  if (offline) return l10n.rateUncertainOffline;
  return switch (cause) {
    RateDoubtCause.network => l10n.rateUncertainNetwork,
    RateDoubtCause.serverBusy => l10n.rateUncertainServerBusy,
    RateDoubtCause.inProgress => l10n.rateUncertainInProgress,
  };
}

/// Titre et texte d'un refus. Reçu au renvoi, un refus ne dit jamais « n'a pas été
/// enregistrée » : le premier envoi a pu aboutir. « Course déjà notée » est vrai dans les deux
/// cas ; « Note impossible » n'a pas de variante au renvoi.
({String title, String text}) rateRefusalTexts(
  AppLocalizations l10n,
  RateRefusal refusal, {
  required bool resent,
}) => switch (refusal) {
  RateRefusal.alreadyRated => (title: l10n.rateAlreadyTitle, text: l10n.rateAlreadyText),
  RateRefusal.notFinished => (title: l10n.rateNotFinishedTitle, text: l10n.rateNotFinishedText),
  RateRefusal.sessionRequired => (
    title: resent ? l10n.rateUncertainTitle : l10n.rateRefusedTitle,
    text: resent ? l10n.rateResentSession : l10n.rateRefusedSession,
  ),
  RateRefusal.forbidden => (
    title: resent ? l10n.rateUncertainTitle : l10n.rateRefusedTitle,
    text: resent ? l10n.rateResentForbidden : l10n.rateRefusedForbidden,
  ),
  RateRefusal.notFound => (
    title: resent ? l10n.rateUncertainTitle : l10n.rateRefusedTitle,
    text: resent ? l10n.rateResentNotFound : l10n.rateRefusedNotFound,
  ),
  RateRefusal.refused => (
    title: resent ? l10n.rateUncertainTitle : l10n.rateRefusedTitle,
    text: resent ? l10n.rateResentOther : l10n.rateRefusedOther,
  ),
};

/// Limite le commentaire à 1 000 caractères comptés comme le cœur (points de code) et
/// retire le caractère nul, que la base ne peut pas conserver.
class _CommentFormatter extends TextInputFormatter {
  const _CommentFormatter();

  @override
  TextEditingValue formatEditUpdate(TextEditingValue oldValue, TextEditingValue newValue) {
    final String clean = newValue.text.replaceAll('\u0000', '');
    if (clean == newValue.text && rateCommentLength(clean) <= rateCommentMaxLength) {
      return newValue;
    }
    final String kept = String.fromCharCodes(clean.runes.take(rateCommentMaxLength));
    return TextEditingValue(text: kept, selection: TextSelection.collapsed(offset: kept.length));
  }
}

/// Écran « Course payée » avec la note (maquette `p_payee`, proposition 62 du design) : zone
/// qui défile (titre, étoiles, commentaire), puis, fixés en bas, une ligne d'état,
/// « Envoyer et terminer » et « Retour à l'accueil ». Ne fait aucun appel réseau : tout passe
/// par [RateRideController]. « Retour à l'accueil » n'envoie rien et ne demande rien.
class RateRideView extends ConsumerStatefulWidget {
  const RateRideView({super.key, required this.onBackHome, this.receiptLink, this.paidSummary});

  /// Termine le suivi et revient à l'accueil.
  final VoidCallback onBackHome;

  /// Accès au reçu de la course payée (L1-PAY-04) ; `null` sans course.
  final Widget? receiptLink;

  /// Ligne sous « Course payée » ; `null` : « Votre paiement est enregistré. ».
  final Widget? paidSummary;

  @override
  ConsumerState<RateRideView> createState() => _RateRideViewState();
}

class _RateRideViewState extends ConsumerState<RateRideView> {
  final TextEditingController _text = TextEditingController();
  final FocusNode _focus = FocusNode();
  final ScrollController _scroll = ScrollController();
  final GlobalKey _fieldKey = GlobalKey();

  /// Hauteur du clavier à la dernière image : le champ est ramené à l'écran à chaque
  /// changement tant qu'il a le focus.
  double _lastInset = 0;

  @override
  void initState() {
    super.initState();
    // L'écran repris sur un état qui garde déjà un commentaire le montre.
    _text.text = ref.read(rateRideProvider).comment;
    _focus.addListener(_onFocus);
  }

  @override
  void dispose() {
    _focus.removeListener(_onFocus);
    _focus.dispose();
    _text.dispose();
    _scroll.dispose();
    super.dispose();
  }

  void _onFocus() {
    if (_focus.hasFocus) _showField();
  }

  /// Amène le champ entièrement à l'écran, avec 24 dp de marge sous lui (celle du
  /// remplissage de [_fieldKey]).
  void _showField() {
    WidgetsBinding.instance.addPostFrameCallback((Duration _) {
      final BuildContext? target = _fieldKey.currentContext;
      if (!mounted || target == null || !_focus.hasFocus) return;
      unawaited(Scrollable.ensureVisible(target, alignment: 1, duration: Duration.zero));
    });
  }

  RateRideController get _controller => ref.read(rateRideProvider.notifier);

  void _back() {
    if (!ref.read(rateRideProvider).canGoBack) return;
    widget.onBackHome();
  }

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final TextTheme text = FidjuTypography.of(context);
    final RateState state = ref.watch(rateRideProvider);
    // Le commentaire de l'état fait foi : un état remis à neuf vide aussi le champ.
    ref.listen<String>(rateRideProvider.select((RateState s) => s.comment), (
      String? previous,
      String next,
    ) {
      if (_text.text != next) {
        _text.value = TextEditingValue(
          text: next,
          selection: TextSelection.collapsed(offset: next.length),
        );
      }
    });

    final double inset = MediaQuery.viewInsetsOf(context).bottom;
    if (inset != _lastInset) {
      _lastInset = inset;
      if (inset > 0 && _focus.hasFocus) _showField();
    }

    if (state.rideId == null) return const Scaffold(backgroundColor: FidjuColors.white);

    final bool finished = state.phase == RatePhase.saved || state.phase == RatePhase.refused;
    // Alerte de cette course encore en attente, partie plus tard ou non envoyée (L1-SAF-01) :
    // elle se lit aussi ici, en tête de la zone qui défile. Vide sans alerte.
    final Widget alertNotice = AlertNotice(rideId: state.rideId);
    // Le geste « retour » du système vaut « Retour à l'accueil » : il termine le suivi, pour que
    // la note ne soit jamais reproposée. Pendant l'envoi il reste bloqué (clavier ouvert, le
    // système ferme d'abord le clavier).
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (bool didPop, Object? result) {
        if (!didPop) _back();
      },
      child: Scaffold(
        backgroundColor: FidjuColors.white,
        body: SafeArea(
          child: Semantics(
            scopesRoute: true,
            explicitChildNodes: true,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                if (state.offline)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(
                      FidjuSpacing.lg,
                      FidjuSpacing.lg,
                      FidjuSpacing.lg,
                      0,
                    ),
                    child: OfflineBanner(
                      key: const ValueKey<String>('rate-offline'),
                      message: l10n.rateOfflineBanner,
                    ),
                  ),
                Expanded(
                  child: finished
                      ? _ResultView(
                          state: state,
                          text: text,
                          onBack: _back,
                          notice: alertNotice,
                          receiptLink: widget.receiptLink,
                        )
                      : _FormView(
                          notice: alertNotice,
                          receiptLink: widget.receiptLink,
                          paidSummary: widget.paidSummary,
                          state: state,
                          text: text,
                          textController: _text,
                          focus: _focus,
                          scroll: _scroll,
                          fieldKey: _fieldKey,
                          keyboardOpen: inset > 0,
                          onScore: _controller.setScore,
                          onComment: _controller.setComment,
                          onSend: () => unawaited(_controller.send()),
                          onBack: _back,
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

/// Saisie : « Course payée », étoiles, commentaire (zone qui défile) ; ligne d'état et boutons
/// (fixes).
class _FormView extends StatelessWidget {
  const _FormView({
    required this.state,
    required this.text,
    required this.textController,
    required this.focus,
    required this.scroll,
    required this.fieldKey,
    required this.keyboardOpen,
    required this.onScore,
    required this.onComment,
    required this.onSend,
    required this.onBack,
    required this.notice,
    this.receiptLink,
    this.paidSummary,
  });

  final Widget notice;
  final Widget? paidSummary;
  final Widget? receiptLink;
  final RateState state;
  final TextTheme text;
  final TextEditingController textController;
  final FocusNode focus;
  final ScrollController scroll;
  final GlobalKey fieldKey;
  final bool keyboardOpen;
  final ValueChanged<int> onScore;
  final ValueChanged<String> onComment;
  final VoidCallback onSend;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final bool sending = state.phase == RatePhase.sending;
    final int? score = state.score;
    final String heading = state.uncertain ? l10n.rateUncertainTitle : l10n.rateTitle;

    final ({IconData? icon, bool busy, String message}) status;
    bool ready = false;
    if (sending) {
      status = (icon: null, busy: true, message: l10n.rateSending);
    } else if (state.offline) {
      status = (
        icon: Icons.wifi_off_outlined,
        busy: false,
        message: state.uncertain
            ? rateUncertainText(l10n, state.doubt!, offline: true)
            : l10n.rateOfflineNotice,
      );
    } else if (state.uncertain) {
      status = (
        icon: Icons.error_outline,
        busy: false,
        message: rateUncertainText(l10n, state.doubt!, offline: false),
      );
    } else if (score != null) {
      ready = true;
      status = (icon: Icons.check_circle_outline, busy: false, message: l10n.rateReady);
    } else {
      status = (icon: Icons.info_outline, busy: false, message: l10n.rateChoose);
    }
    // Clavier ouvert : « Votre note sera envoyée à FIDJU. » et « Retour à l'accueil » sont
    // masqués le temps de la saisie. Une ligne qui explique pourquoi le bouton est inactif ou
    // ce qui a échoué reste visible.
    final bool hideStatus = keyboardOpen && ready;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Expanded(
          child: _HintedScroll(
            controller: scroll,
            padding: const EdgeInsets.fromLTRB(
              FidjuSpacing.lg,
              FidjuSpacing.lg,
              FidjuSpacing.lg,
              0,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                notice,
                Row(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: <Widget>[
                    ExcludeSemantics(
                      child: Container(
                        width: 52,
                        height: 52,
                        decoration: const BoxDecoration(
                          color: FidjuColors.greenLight,
                          shape: BoxShape.circle,
                        ),
                        child: const Icon(Icons.check, color: FidjuColors.green, size: 28),
                      ),
                    ),
                    const SizedBox(width: FidjuSpacing.md),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: <Widget>[
                          Semantics(
                            header: true,
                            child: Text(
                              l10n.trackingPaidTitle,
                              key: const ValueKey<String>('rate-paid-title'),
                              style: text.headlineLarge,
                            ),
                          ),
                          paidSummary ??
                              Text(
                                l10n.trackingPaidText,
                                key: const ValueKey<String>('rate-paid-text'),
                                style: text.bodyLarge!.copyWith(color: FidjuColors.gray600),
                              ),
                        ],
                      ),
                    ),
                  ],
                ),
                if (receiptLink != null) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.sm),
                  receiptLink!,
                ],
                const SizedBox(height: FidjuSpacing.lg),
                Semantics(
                  header: true,
                  child: Text(heading, key: const ValueKey<String>('rate-title'), style: text.titleLarge),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                Semantics(
                  container: true,
                  label: heading,
                  child: _Stars(
                    key: const ValueKey<String>('rate-stars'),
                    score: score,
                    locked: state.locked,
                    onScore: onScore,
                  ),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                Semantics(
                  liveRegion: true,
                  container: true,
                  child: Text(
                    score == null ? l10n.rateNoStar : l10n.rateStars(score),
                    key: const ValueKey<String>('rate-value'),
                    textAlign: TextAlign.center,
                    style: text.labelLarge!.copyWith(fontWeight: FontWeight.w700),
                  ),
                ),
                const SizedBox(height: FidjuSpacing.lg),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.baseline,
                  textBaseline: TextBaseline.alphabetic,
                  children: <Widget>[
                    Expanded(
                      child: ExcludeSemantics(
                        child: Text(
                          l10n.rateCommentLabel,
                          key: const ValueKey<String>('rate-comment-label'),
                          style: text.labelLarge!.copyWith(fontWeight: FontWeight.w700),
                        ),
                      ),
                    ),
                    const SizedBox(width: FidjuSpacing.sm),
                    ExcludeSemantics(
                      child: Text(
                        l10n.rateCommentCounter(formatXofNumber(rateCommentLength(state.comment))),
                        key: const ValueKey<String>('rate-counter'),
                        style: text.bodyLarge!.copyWith(color: FidjuColors.gray600),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: FidjuSpacing.sm),
                // Lue avec le champ (indication), pas une seconde fois à part.
                ExcludeSemantics(
                  child: Row(
                    key: const ValueKey<String>('rate-notice'),
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      const Icon(Icons.info_outline, size: 18, color: FidjuColors.gray600),
                      const SizedBox(width: FidjuSpacing.sm),
                      Expanded(
                        child: Text(
                          l10n.rateCommentNotice,
                          style: text.bodyMedium!.copyWith(color: FidjuColors.gray600),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: FidjuSpacing.sm),
                // Le remplissage du bas fait la marge de 24 dp que [ensureVisible] garde sous le
                // champ.
                Padding(
                  key: fieldKey,
                  padding: const EdgeInsets.only(bottom: FidjuSpacing.xxl),
                  child: Semantics(
                    label: l10n.rateCommentLabel,
                    hint: l10n.rateCommentNotice,
                    // Au repos et vide : fond gris clair et filet clair ; au focus ou rempli : blanc à
                    // contour noir ; verrouillé : fond gris et filet clair (maquette 02, 03, 04, 08).
                    child: ListenableBuilder(
                      listenable: focus,
                      builder: (BuildContext context, Widget? child) {
                        final bool active =
                            !state.locked && (focus.hasFocus || state.comment.isNotEmpty);
                        OutlineInputBorder border(Color color, double width) => OutlineInputBorder(
                          borderRadius: BorderRadius.circular(FidjuRadii.field),
                          borderSide: BorderSide(color: color, width: width),
                        );
                        return TextField(
                          key: const ValueKey<String>('rate-comment'),
                          controller: textController,
                          focusNode: focus,
                          readOnly: state.locked,
                          minLines: 3,
                          maxLines: 3,
                          keyboardType: TextInputType.multiline,
                          textCapitalization: TextCapitalization.sentences,
                          enableIMEPersonalizedLearning: false,
                          autocorrect: false,
                          enableSuggestions: false,
                          inputFormatters: const <TextInputFormatter>[_CommentFormatter()],
                          onChanged: onComment,
                          style: text.bodyLarge,
                          decoration: InputDecoration(
                            contentPadding: const EdgeInsets.all(FidjuSpacing.lg),
                            filled: true,
                            fillColor: active ? FidjuColors.white : FidjuColors.gray50,
                            enabledBorder: active
                                ? border(FidjuColors.black, 2)
                                : border(FidjuColors.gray200, 1.5),
                            focusedBorder: state.locked
                                ? border(FidjuColors.gray200, 1.5)
                                : border(FidjuColors.black, 2),
                          ),
                        );
                      },
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
        ConstrainedBox(
          constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * _footerMaxShare),
          child: SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(
              FidjuSpacing.lg,
              0,
              FidjuSpacing.lg,
              FidjuSpacing.lg,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                if (!hideStatus) ...<Widget>[
                  _StatusLine(
                    key: const ValueKey<String>('rate-status'),
                    icon: status.icon,
                    busy: status.busy,
                    message: status.message,
                    text: text,
                  ),
                  const SizedBox(height: FidjuSpacing.sm),
                ],
                _ActionButton(
                  key: const ValueKey<String>('rate-send'),
                  label: state.uncertain ? l10n.rateRetry : l10n.rateSend,
                  primary: true,
                  onPressed: state.canSend ? onSend : null,
                ),
                if (!keyboardOpen) ...<Widget>[
                  const SizedBox(height: FidjuSpacing.sm),
                  _ActionButton(
                    key: const ValueKey<String>('rate-back'),
                    label: l10n.trackingBackHome,
                    primary: false,
                    onPressed: state.canGoBack ? onBack : null,
                  ),
                ],
              ],
            ),
          ),
        ),
      ],
    );
  }
}

/// Note enregistrée (`201`) ou refus du cœur : gabarit « formulaire », pastille, titre, texte
/// et « Retour à l'accueil » (jaune, jamais rouge). L'écran ne rappelle pas le commentaire et
/// ne promet rien sur le chauffeur.
class _ResultView extends StatelessWidget {
  const _ResultView({
    required this.state,
    required this.text,
    required this.onBack,
    required this.notice,
    this.receiptLink,
  });

  final Widget notice;
  final Widget? receiptLink;

  final RateState state;
  final TextTheme text;
  final VoidCallback onBack;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    final bool saved = state.phase == RatePhase.saved;
    final RateRefusal refusal = state.refusal ?? RateRefusal.refused;
    final ({String title, String text}) refused = rateRefusalTexts(
      l10n,
      refusal,
      resent: state.resent,
    );
    final bool info =
        refusal == RateRefusal.alreadyRated || refusal == RateRefusal.notFinished;
    final int? score = state.score;
    return Center(
      child: SingleChildScrollView(
        key: const ValueKey<String>('rate-result'),
        padding: const EdgeInsets.all(FidjuSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: <Widget>[
            notice,
            Center(
              child: ExcludeSemantics(
                child: Container(
                  width: 80,
                  height: 80,
                  decoration: BoxDecoration(
                    color: saved ? FidjuColors.greenLight : FidjuColors.yellowLight,
                    shape: BoxShape.circle,
                    border: saved ? null : Border.all(color: FidjuColors.yellow, width: 2),
                  ),
                  child: Icon(
                    saved ? Icons.check : (info ? Icons.info_outline : Icons.error_outline),
                    color: saved ? FidjuColors.green : FidjuColors.black,
                    size: 40,
                  ),
                ),
              ),
            ),
            const SizedBox(height: FidjuSpacing.lg),
            Semantics(
              liveRegion: true,
              container: true,
              child: Column(
                children: <Widget>[
                  Semantics(
                    header: true,
                    child: Text(
                      saved ? l10n.rateSavedTitle : refused.title,
                      key: const ValueKey<String>('rate-result-title'),
                      textAlign: TextAlign.center,
                      style: text.headlineLarge,
                    ),
                  ),
                  const SizedBox(height: FidjuSpacing.md),
                  Text(
                    saved ? l10n.rateSavedText : refused.text,
                    key: const ValueKey<String>('rate-result-text'),
                    textAlign: TextAlign.center,
                    style: text.bodyLarge,
                  ),
                ],
              ),
            ),
            if (saved && score != null) ...<Widget>[
              const SizedBox(height: FidjuSpacing.lg),
              ExcludeSemantics(child: _StarGlyphs(score: score, size: 32)),
              const SizedBox(height: FidjuSpacing.sm),
              Text(
                l10n.rateSavedYours(l10n.rateStars(score)),
                key: const ValueKey<String>('rate-result-score'),
                textAlign: TextAlign.center,
                style: text.labelLarge!.copyWith(fontWeight: FontWeight.w700),
              ),
            ],
            const SizedBox(height: FidjuSpacing.xxl),
            _ActionButton(
              key: const ValueKey<String>('rate-back'),
              label: l10n.trackingBackHome,
              primary: true,
              onPressed: onBack,
            ),
            // Après un refus, le reçu n'est proposé que si la course est bien payée.
            if (receiptLink != null && (saved || refusal == RateRefusal.alreadyRated)) ...<Widget>[
              const SizedBox(height: FidjuSpacing.sm),
              receiptLink!,
            ],
          ],
        ),
      ),
    );
  }
}

/// Étoile pleine (jaune, contour noir) ou vide (contour gris) : la valeur ne repose pas sur la
/// couleur seule, elle est aussi écrite en toutes lettres sous les étoiles.
class _StarGlyph extends StatelessWidget {
  const _StarGlyph({required this.filled, required this.size});

  final bool filled;
  final double size;

  @override
  Widget build(BuildContext context) => ExcludeSemantics(
    child: filled
        ? Stack(
            alignment: Alignment.center,
            children: <Widget>[
              Icon(Icons.star_rounded, size: size, color: FidjuColors.yellow),
              Icon(Icons.star_border_rounded, size: size, color: FidjuColors.black),
            ],
          )
        : Icon(Icons.star_border_rounded, size: size, color: FidjuColors.gray600),
  );
}

/// Les cinq étoiles en lecture seule jusqu'à [score].
class _StarGlyphs extends StatelessWidget {
  const _StarGlyphs({required this.score, required this.size});

  final int score;
  final double size;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisAlignment: MainAxisAlignment.center,
    children: <Widget>[
      for (int n = 1; n <= _starCount; n++) ...<Widget>[
        if (n > 1) const SizedBox(width: FidjuSpacing.sm),
        _StarGlyph(filled: n <= score, size: size),
      ],
    ],
  );
}

/// Les cinq étoiles à toucher : cinq boutons radio de 56 dp (48 dp au moins sur un écran très
/// étroit), nommés par le titre qui les précède ; chacun lit sa valeur (« 4 étoiles sur 5 »).
/// Verrouillées (non tactiles, mêmes couleurs) pendant l'envoi et sous une note non confirmée.
class _Stars extends StatelessWidget {
  const _Stars({super.key, required this.score, required this.locked, required this.onScore});

  final int? score;
  final bool locked;
  final ValueChanged<int> onScore;

  @override
  Widget build(BuildContext context) {
    final AppLocalizations l10n = AppLocalizations.of(context);
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) {
        final double size = ((constraints.maxWidth - FidjuSpacing.sm * (_starCount - 1)) /
                _starCount)
            .clamp(48.0, 56.0);
        return Row(
          mainAxisAlignment: MainAxisAlignment.center,
          children: <Widget>[
            for (int n = 1; n <= _starCount; n++) ...<Widget>[
              if (n > 1) const SizedBox(width: FidjuSpacing.sm),
              Semantics(
                key: ValueKey<String>('rate-star-$n'),
                container: true,
                inMutuallyExclusiveGroup: true,
                checked: score == n,
                enabled: !locked,
                label: l10n.rateStars(n),
                excludeSemantics: true,
                onTap: locked ? null : () => onScore(n),
                child: Material(
                  type: MaterialType.transparency,
                  child: InkWell(
                    customBorder: const CircleBorder(),
                    onTap: locked ? null : () => onScore(n),
                    child: SizedBox.square(
                      dimension: size,
                      child: Center(child: _StarGlyph(filled: score != null && n <= score!, size: 36)),
                    ),
                  ),
                ),
              ),
            ],
          ],
        );
      },
    );
  }
}

/// Ligne d'état au-dessus des boutons : dit pourquoi le bouton est inactif, ou ce qui suit.
class _StatusLine extends StatelessWidget {
  const _StatusLine({
    super.key,
    required this.icon,
    required this.busy,
    required this.message,
    required this.text,
  });

  final IconData? icon;

  /// Envoi en cours : un anneau jaune sur disque noir précède le texte.
  final bool busy;
  final String message;
  final TextTheme text;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    container: true,
    child: DecoratedBox(
      decoration: BoxDecoration(
        color: FidjuColors.gray50,
        borderRadius: BorderRadius.circular(FidjuRadii.card),
      ),
      child: Padding(
        padding: const EdgeInsets.all(FidjuSpacing.md),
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
                          backgroundColor: FidjuColors.gray600,
                          strokeWidth: 3,
                        ),
                      ),
                    )
                  : Icon(icon, size: 22),
            ),
            const SizedBox(width: FidjuSpacing.md),
            Expanded(
              child: Text(
                message,
                style: text.bodyLarge!.copyWith(fontWeight: FontWeight.w600),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Bouton de 60 dp au moins : jaune (principal) ou contour noir (secondaire) ; gris quand il
/// est inactif. La raison de l'inactivité est dite par la ligne d'état, pas sous le bouton.
class _ActionButton extends StatelessWidget {
  const _ActionButton({
    super.key,
    required this.label,
    required this.primary,
    required this.onPressed,
  });

  final String label;
  final bool primary;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final bool enabled = onPressed != null;
    final Color background = !enabled
        ? FidjuColors.gray200
        : (primary ? FidjuColors.yellow : FidjuColors.white);
    final Color foreground = enabled ? FidjuColors.black : FidjuColors.gray600;
    final TextStyle style = FidjuTypography.of(
      context,
    ).labelLarge!.copyWith(color: foreground, fontWeight: FontWeight.w700);
    return TextButton(
      onPressed: onPressed,
      style: ButtonStyle(
        minimumSize: WidgetStatePropertyAll<Size>(
          Size(FidjuMetrics.touchTarget(context), FidjuMetrics.buttonHeight(context)),
        ),
        padding: const WidgetStatePropertyAll<EdgeInsets>(
          EdgeInsets.symmetric(horizontal: FidjuSpacing.xl, vertical: FidjuSpacing.md),
        ),
        backgroundColor: WidgetStatePropertyAll<Color>(background),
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
      child: Text(label, textAlign: TextAlign.center, style: style),
    );
  }
}

/// Corps défilant avec un indice « il y a la suite » au pied : dégradé de 24 dp et chevron,
/// visibles seulement tant qu'il reste du contenu sous le bord (charte, indice de défilement,
/// proposition 19). Même comportement que celui de l'écran d'annulation.
class _HintedScroll extends StatefulWidget {
  const _HintedScroll({required this.controller, required this.padding, required this.child});

  final ScrollController controller;
  final EdgeInsets padding;
  final Widget child;

  @override
  State<_HintedScroll> createState() => _HintedScrollState();
}

class _HintedScrollState extends State<_HintedScroll> {
  bool _more = false;

  @override
  void initState() {
    super.initState();
    widget.controller.addListener(_update);
  }

  @override
  void dispose() {
    widget.controller.removeListener(_update);
    super.dispose();
  }

  void _update() {
    if (!mounted || !widget.controller.hasClients) return;
    final ScrollPosition position = widget.controller.position;
    final bool more = position.pixels < position.maxScrollExtent - 1;
    if (more != _more) setState(() => _more = more);
  }

  @override
  Widget build(BuildContext context) => Stack(
    children: <Widget>[
      NotificationListener<ScrollMetricsNotification>(
        onNotification: (ScrollMetricsNotification _) {
          // Les dimensions changent (texte agrandi, clavier, contenu qui évolue) : relire après
          // la mise en page.
          WidgetsBinding.instance.addPostFrameCallback((Duration _) => _update());
          return false;
        },
        child: SingleChildScrollView(
          key: const ValueKey<String>('rate-scroll'),
          controller: widget.controller,
          padding: widget.padding,
          child: widget.child,
        ),
      ),
      if (_more)
        const Positioned(
          left: 0,
          right: 0,
          bottom: 0,
          height: 24,
          child: IgnorePointer(
            child: ExcludeSemantics(
              child: DecoratedBox(
                key: ValueKey<String>('rate-scroll-hint'),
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
        ),
    ],
  );
}
