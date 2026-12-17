import 'queue_models.dart';

/// Message affiché après « Réessayer l'envoi ».
enum QueueNotice {
  /// Aucun message.
  none,

  /// L'appareil n'a pas de réseau : rien n'est parti, rien n'est perdu.
  stillOffline,

  /// Le réseau est présent mais des actions n'ont pas pu partir.
  stillWaiting,
}

/// État de l'écran « En attente d'envoi ».
class QueueState {
  const QueueState({
    this.loaded = false,
    this.lines = const <QueueLine>[],
    this.retrying = false,
    this.notice = QueueNotice.none,
    this.leftUnsent = false,
  });

  /// Vrai dès que la file a été lue une première fois.
  final bool loaded;
  final List<QueueLine> lines;

  /// Un renvoi est en cours.
  final bool retrying;
  final QueueNotice notice;

  /// Une action vue depuis l'ouverture de l'écran a quitté la liste sans résultat
  /// (supprimée à l'âge maximal, ou résultat pas encore connu) : elle n'est ni « envoyée »
  /// ni « refusée », et « tout est envoyé » ne peut plus être dit.
  final bool leftUnsent;

  int _count(QueueLineStatus status) => lines.where((QueueLine l) => l.status == status).length;

  /// Actions encore gardées sur le téléphone.
  int get waitingCount => _count(QueueLineStatus.waiting);

  /// Actions acceptées par le serveur depuis l'ouverture de l'écran.
  int get sentCount => _count(QueueLineStatus.sent);

  /// Actions refusées par le serveur depuis l'ouverture de l'écran.
  int get refusedCount => _count(QueueLineStatus.refused);

  /// Toutes les actions vues sont parties : « Tout est envoyé ». Jamais si une action
  /// a quitté la liste sans être envoyée ([leftUnsent]).
  bool get allSent =>
      !leftUnsent && lines.isNotEmpty && lines.every((QueueLine l) => l.status == QueueLineStatus.sent);

  QueueState copyWith({
    bool? loaded,
    List<QueueLine>? lines,
    bool? retrying,
    QueueNotice? notice,
    bool? leftUnsent,
  }) => QueueState(
    loaded: loaded ?? this.loaded,
    lines: lines ?? this.lines,
    retrying: retrying ?? this.retrying,
    notice: notice ?? this.notice,
    leftUnsent: leftUnsent ?? this.leftUnsent,
  );
}
