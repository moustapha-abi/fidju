import 'dart:async';
import 'dart:io' show WebSocket;

/// Canal texte sous le client STOMP : un WebSocket en production, un faux en test.
abstract interface class StompTransport {
  /// Trames texte reçues. Le flux se termine (ou échoue) quand la connexion se ferme.
  Stream<String> get incoming;

  /// Envoie un texte (une trame STOMP, ou une fin de ligne de battement de cœur).
  void send(String data);

  /// Ferme la connexion. Sans effet si elle est déjà fermée.
  Future<void> close();
}

/// Ouvre un [StompTransport] vers [url].
typedef StompConnector = Future<StompTransport> Function(Uri url);

/// [StompTransport] appuyé sur le WebSocket de `dart:io`.
class WebSocketStompTransport implements StompTransport {
  WebSocketStompTransport._(this._socket);

  final WebSocket _socket;

  /// Ouvre la connexion WebSocket (`wss://` en recette et production).
  ///
  /// Le jeton n'est pas envoyé ici : il part dans la trame STOMP `CONNECT`.
  static Future<StompTransport> connect(Uri url) async {
    final WebSocket socket = await WebSocket.connect(url.toString());
    return WebSocketStompTransport._(socket);
  }

  @override
  Stream<String> get incoming =>
      _socket.where((dynamic event) => event is String).cast<String>();

  @override
  void send(String data) => _socket.add(data);

  @override
  Future<void> close() => _socket.close();
}
