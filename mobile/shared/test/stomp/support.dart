import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

/// Faux canal : garde ce que le client écrit, rend ce que le « serveur » envoie.
class FakeTransport implements StompTransport {
  final StreamController<String> _incoming = StreamController<String>();

  /// Textes écrits par le client, dans l'ordre (trames et battements de cœur).
  final List<String> sent = <String>[];

  /// Vrai une fois [close] appelé par le client.
  bool closed = false;

  @override
  Stream<String> get incoming => _incoming.stream;

  @override
  void send(String data) => sent.add(data);

  @override
  Future<void> close() async {
    closed = true;
  }

  /// Le serveur envoie une trame.
  void serverSends(StompFrame frame) => _incoming.add(frame.encode());

  /// Le serveur envoie un texte brut (battement de cœur, trame coupée).
  void serverSendsRaw(String text) => _incoming.add(text);

  /// Le serveur ferme la connexion.
  void serverCloses() => unawaited(_incoming.close());

  /// Trames (sans battements de cœur) écrites par le client.
  List<StompFrame> get frames {
    final StompFrameDecoder decoder = StompFrameDecoder();
    return <StompFrame>[for (final String text in sent) ...decoder.add(text)];
  }

  /// Commandes des trames écrites, dans l'ordre.
  List<String> get commands => frames.map((StompFrame f) => f.command).toList();

  /// Trames d'une commande donnée.
  List<StompFrame> framesOf(String command) =>
      frames.where((StompFrame f) => f.command == command).toList();

  /// Nombre de battements de cœur (fins de ligne seules) envoyés.
  int get beats => sent.where((String s) => s == '\n').length;
}

/// Faux minuteur piloté à la main.
class FakeTimer implements Timer {
  FakeTimer(this.due, this.callback);

  final Duration due;
  final void Function() callback;
  bool active = true;

  @override
  bool get isActive => active;

  @override
  int get tick => 0;

  @override
  void cancel() => active = false;
}

/// Horloge simulée : les minuteurs du client ne partent que sur [advance].
class FakeClock {
  Duration now = Duration.zero;
  final List<FakeTimer> timers = <FakeTimer>[];

  Timer create(Duration delay, void Function() callback) {
    final FakeTimer timer = FakeTimer(now + delay, callback);
    timers.add(timer);
    return timer;
  }

  /// Délais restants des minuteurs actifs, du plus proche au plus lointain.
  List<Duration> get pending {
    final List<Duration> remaining = <Duration>[
      for (final FakeTimer t in timers)
        if (t.active) t.due - now,
    ]..sort();
    return remaining;
  }

  /// Fait avancer le temps, en déclenchant les minuteurs échus dans l'ordre.
  Future<void> advance(Duration duration) async {
    final Duration target = now + duration;
    while (true) {
      final List<FakeTimer> due = <FakeTimer>[
        for (final FakeTimer t in timers)
          if (t.active && t.due <= target) t,
      ]..sort((FakeTimer a, FakeTimer b) => a.due.compareTo(b.due));
      if (due.isEmpty) break;
      final FakeTimer next = due.first;
      now = next.due;
      next.active = false;
      next.callback();
      await pumpEventQueue();
    }
    now = target;
    await pumpEventQueue();
  }
}

/// Tirage fixe, pour des délais de reconnexion prévisibles.
class FixedRandom implements math.Random {
  FixedRandom(this.value);

  final double value;

  @override
  bool nextBool() => value >= 0.5;

  @override
  double nextDouble() => value;

  @override
  int nextInt(int max) => (value * max).floor();
}

/// Fausse session : jeton, renouvellement et fins de session notés.
class FakeAuth implements StompAuth {
  String? token = 'jeton-1';
  int epoch = 1;
  int version = 1;
  int issued = 1;

  /// Le renouvellement réussit-il ?
  bool renewResult = true;

  /// Erreur levée par le renouvellement (panne passagère).
  Object? renewError;

  /// Erreur levée en lisant le jeton.
  Object? credentialsError;

  final List<String> calls = <String>[];

  @override
  Future<StompCredentials?> credentials() async {
    calls.add('credentials');
    final Object? error = credentialsError;
    if (error != null) throw error;
    final String? current = token;
    if (current == null) return null;
    return StompCredentials(token: current, epoch: epoch, tokenVersion: version);
  }

  @override
  Future<bool> renew(StompCredentials used) async {
    calls.add('renew');
    final Object? error = renewError;
    if (error != null) throw error;
    if (renewResult) {
      issued++;
      token = 'jeton-$issued';
      version++;
    }
    return renewResult;
  }

  @override
  Future<void> sessionRefused(StompCredentials used) async => calls.add('refused');

  @override
  Future<void> accountDisabled(StompCredentials used) async => calls.add('disabled');

  @override
  Future<void> tabletRefused(StompCredentials used, SessionEndReason reason) async =>
      calls.add('tablet:${reason.name}');
}

/// Client sur faux canaux, faux temps et fausse session.
class StompHarness {
  StompHarness({
    StompConfig config = const StompConfig(),
    double randomValue = 0,
    FakeAuth? auth,
  }) : auth = auth ?? FakeAuth() {
    client = StompClient(
      url: Uri.parse('wss://api.test/ws'),
      auth: this.auth,
      connect: _connect,
      config: config,
      random: FixedRandom(randomValue),
      timers: clock.create,
    );
    client.statuses.listen(statuses.add);
  }

  final FakeAuth auth;
  final FakeClock clock = FakeClock();
  late final StompClient client;
  final List<FakeTransport> transports = <FakeTransport>[];
  final List<StompStatus> statuses = <StompStatus>[];

  /// Les prochaines ouvertures échouent-elles ?
  bool connectFails = false;

  FakeTransport get last => transports.last;

  /// Retient l'ouverture du canal tant qu'il n'est pas terminé.
  Completer<StompTransport>? gate;

  Future<StompTransport> _connect(Uri url) async {
    if (connectFails) throw StateError('connexion impossible');
    final Completer<StompTransport>? pending = gate;
    if (pending != null) return pending.future;
    final FakeTransport transport = FakeTransport();
    transports.add(transport);
    return transport;
  }

  /// Démarre et laisse passer l'ouverture du canal.
  Future<void> start() async {
    client.start();
    await pumpEventQueue();
  }

  /// Démarre, puis le serveur répond `CONNECTED`.
  Future<void> connect({String? heartBeat}) async {
    await start();
    await serverSends(
      StompFrame(
        'CONNECTED',
        headers: <String, String>{
          'version': '1.2',
          'heart-beat': ?heartBeat,
        },
      ),
    );
  }

  Future<void> serverSends(StompFrame frame) async {
    last.serverSends(frame);
    await pumpEventQueue();
  }

  Future<void> serverError(String code) =>
      serverSends(StompFrame('ERROR', headers: <String, String>{'message': code}));

  /// Message du serveur sur l'abonnement [subscription].
  Future<void> serverMessage(
    StompSubscription subscription, {
    String type = 'RIDE_STATUS_CHANGED',
    String messageId = '0192b6f5-2c64-7e88-b512-9061d34eb176',
    Object? data = const <String, Object?>{},
  }) {
    return serverSends(
      StompFrame(
        'MESSAGE',
        headers: <String, String>{
          'subscription': subscription.id,
          'destination': subscription.destination,
          'message-id': 'm-$messageId',
          'content-type': 'application/json',
        },
        body: jsonEncode(<String, Object?>{
          'type': type,
          'messageId': messageId,
          'sentAt': '2026-12-07T09:14:03Z',
          'data': data,
        }),
      ),
    );
  }
}
