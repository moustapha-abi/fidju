import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';

import '../order/support.dart' show FakeSession, rideId;

/// Valeur « non fournie » de `serverPosition(data:)`.
const Object absentData = Object();

/// Faux canal du direct : garde ce que le client écrit, rend ce que le « serveur » envoie.
class LiveTransport implements StompTransport {
  LiveTransport(this.onSend);

  /// Appelé à chaque texte écrit par le client.
  final void Function(String data) onSend;

  final StreamController<String> _incoming = StreamController<String>();

  /// Textes écrits par le client.
  final List<String> sent = <String>[];

  /// Vrai une fois le canal fermé par le client.
  bool closed = false;

  @override
  Stream<String> get incoming => _incoming.stream;

  @override
  void send(String data) {
    sent.add(data);
    onSend(data);
  }

  @override
  Future<void> close() async {
    closed = true;
  }

  /// Trames écrites par le client (battements de cœur exclus).
  List<StompFrame> get frames {
    final StompFrameDecoder decoder = StompFrameDecoder();
    return <StompFrame>[for (final String text in sent) ...decoder.add(text)];
  }

  /// Commandes des trames écrites, dans l'ordre.
  List<String> get commands => frames.map((StompFrame f) => f.command).toList();

  /// Le serveur envoie une trame.
  void serverSends(StompFrame frame) => _incoming.add(frame.encode());

  /// Le serveur ferme la connexion.
  void serverCloses() => unawaited(_incoming.close());
}

/// Tirage nul : délais de reconnexion sans part aléatoire.
class _NoRandom implements math.Random {
  @override
  bool nextBool() => false;

  @override
  double nextDouble() => 0;

  @override
  int nextInt(int max) => 0;
}

/// [StompAuth] adossé à la fausse session des tests de l'app : mêmes
/// conséquences que `SessionStompAuth` (testé dans `fidju_shared`), sur les
/// compteurs de [FakeSession].
class FakeSessionAuth implements StompAuth {
  FakeSessionAuth(this.session);

  final FakeSession session;

  @override
  Future<StompCredentials?> credentials() async =>
      StompCredentials(token: 'jeton-test', epoch: session.epoch, tokenVersion: 0);

  @override
  Future<bool> renew(StompCredentials used) async {
    final bool renewed = await session.renewAfterUnauthorized(
      epoch: used.epoch,
      version: used.tokenVersion,
    );
    if (!renewed) await session.endBecause(SessionEndReason.unauthorized, epoch: used.epoch);
    return renewed;
  }

  @override
  Future<void> sessionRefused(StompCredentials used) =>
      session.endBecause(SessionEndReason.unauthorized, epoch: used.epoch);

  @override
  Future<void> accountDisabled(StompCredentials used) =>
      session.endBecause(SessionEndReason.accountDisabled, epoch: used.epoch);

  @override
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason) =>
      session.endBecause(reason, epoch: used.epoch);
}

/// Direct de test : un vrai [StompClient] sur de faux canaux, avec les minuteurs
/// du test (le temps du `WidgetTester` les fait avancer).
class LiveHarness {
  /// Les prochaines ouvertures échouent-elles (direct indisponible) ?
  bool connectFails = false;

  /// Canaux ouverts, dans l'ordre.
  final List<LiveTransport> transports = <LiveTransport>[];

  /// Nombre de relectures REST au moment de chaque `SUBSCRIBE` envoyé.
  final List<int> restCallsAtSubscribe = <int>[];

  /// Compteur de relectures REST, à brancher sur le faux cœur.
  int Function() restCalls = () => 0;

  late StompClient client;

  /// Crée le client, à brancher sur [pumpTracking] (paramètre `live`).
  StompClient build(FakeSession session) {
    client = StompClient(
      url: Uri.parse('wss://api.test/ws'),
      auth: FakeSessionAuth(session),
      connect: _connect,
      random: _NoRandom(),
    );
    return client;
  }

  LiveTransport get last => transports.last;

  Future<StompTransport> _connect(Uri url) async {
    if (connectFails) throw StateError('connexion impossible');
    final LiveTransport transport = LiveTransport((String data) {
      if (data.startsWith('SUBSCRIBE')) restCallsAtSubscribe.add(restCalls());
    });
    transports.add(transport);
    return transport;
  }

  /// Le serveur répond `CONNECTED` sur le dernier canal.
  void serverConnected() {
    last.serverSends(
      const StompFrame('CONNECTED', headers: <String, String>{'version': '1.2'}),
    );
  }

  /// Le serveur envoie une trame `ERROR`.
  void serverError(String code) {
    last.serverSends(StompFrame('ERROR', headers: <String, String>{'message': code}));
  }

  /// Message du statut de la course ([ride] : objet `Ride` complet).
  void serverMessage(
    String type,
    Map<String, Object?>? ride, {
    required String messageId,
    int? revision,
    int subscriptionIndex = 0,
  }) {
    final List<StompFrame> subscribes = last.frames
        .where((StompFrame f) => f.command == 'SUBSCRIBE')
        .toList();
    last.serverSends(
      StompFrame(
        'MESSAGE',
        headers: <String, String>{
          'subscription': subscribes[subscriptionIndex].headers['id']!,
          'destination': '/topic/rides/$rideId/status',
          'message-id': 'm-$messageId',
        },
        body: jsonEncode(<String, Object?>{
          'type': type,
          'messageId': messageId,
          'sentAt': '2026-12-07T09:14:03Z',
          'data': <String, Object?>{
            'rideId': rideId,
            'revision': revision,
            'ride': ride,
          },
        }),
      ),
    );
  }

  /// Destinations des `SUBSCRIBE` écrits sur le dernier canal, dans l'ordre.
  List<String> get subscribedDestinations => <String>[
    for (final StompFrame f in last.frames)
      if (f.command == 'SUBSCRIBE') f.headers['destination']!,
  ];

  /// Identifiant STOMP de l'abonnement à la position sur le dernier canal ; `null` sans abonnement.
  String? get positionSubscriptionId {
    for (final StompFrame f in last.frames) {
      if (f.command == 'SUBSCRIBE' && f.headers['destination']!.endsWith('/driver-position')) {
        return f.headers['id'];
      }
    }
    return null;
  }

  /// Identifiants désabonnés sur le dernier canal.
  List<String> get unsubscribedIds => <String>[
    for (final StompFrame f in last.frames)
      if (f.command == 'UNSUBSCRIBE') f.headers['id']!,
  ];

  /// Message de position du chauffeur sur l'abonnement à la position du dernier canal.
  /// [data] remplace tout le contenu (message mal formé) ; sinon le contenu est celui du contrat.
  void serverPosition({
    required String messageId,
    String type = 'DRIVER_POSITION',
    String positionRideId = rideId,
    Object? point = absentData,
    Object? recordedAt = '2026-12-18T10:41:13Z',
    Object? pickupEtaSeconds = 120,
    Object? data = absentData,
  }) {
    final String? id = positionSubscriptionId;
    if (id == null) throw StateError('aucun abonnement à la position');
    last.serverSends(
      StompFrame(
        'MESSAGE',
        headers: <String, String>{
          'subscription': id,
          'destination': '/topic/rides/$rideId/driver-position',
          'message-id': 'm-$messageId',
        },
        body: jsonEncode(<String, Object?>{
          'type': type,
          'messageId': messageId,
          'sentAt': '2026-12-18T10:41:15Z',
          'data': identical(data, absentData)
              ? <String, Object?>{
                  'rideId': positionRideId,
                  'point': identical(point, absentData)
                      ? <String, Object?>{'lat': 12.5620, 'lng': -16.2712}
                      : point,
                  'headingDegrees': null,
                  'recordedAt': recordedAt,
                  'pickupEtaSeconds': pickupEtaSeconds,
                }
              : data,
        }),
      ),
    );
  }
}
