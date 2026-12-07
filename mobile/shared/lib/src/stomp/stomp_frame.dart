/// Trame STOMP 1.2 (commande, en-têtes, corps).
///
/// Le client ne fabrique que `CONNECT`, `SUBSCRIBE`, `UNSUBSCRIBE` et
/// `DISCONNECT` : aucune trame `SEND` n'existe dans ce paquet (les clients ne
/// font que s'abonner, `docs/api/websocket.md`, section 1).
class StompFrame {
  /// Crée une trame.
  const StompFrame(this.command, {this.headers = const <String, String>{}, this.body = ''});

  /// Commande (`CONNECT`, `CONNECTED`, `MESSAGE`, `ERROR`…).
  final String command;

  /// En-têtes, dans l'ordre de leur écriture.
  final Map<String, String> headers;

  /// Corps (JSON UTF-8 pour un `MESSAGE`).
  final String body;

  /// Écrit la trame : commande, en-têtes, ligne vide, corps, octet nul.
  ///
  /// Les en-têtes sont échappés (`\\`, `\n`, `\r`, `\c` pour `:`), sauf pour
  /// `CONNECT` et `CONNECTED` que STOMP 1.2 exclut de l'échappement.
  String encode() {
    final bool escaped = command != 'CONNECT' && command != 'CONNECTED';
    final StringBuffer out = StringBuffer()
      ..write(command)
      ..write('\n');
    headers.forEach((String name, String value) {
      out
        ..write(escaped ? _escape(name) : name)
        ..write(':')
        ..write(escaped ? _escape(value) : value)
        ..write('\n');
    });
    out
      ..write('\n')
      ..write(body)
      ..write('\u0000');
    return out.toString();
  }

  @override
  String toString() => 'StompFrame($command)';

  static String _escape(String value) => value
      .replaceAll('\\', '\\\\')
      .replaceAll('\n', '\\n')
      .replaceAll('\r', '\\r')
      .replaceAll(':', '\\c');

  static String _unescape(String value) {
    if (!value.contains('\\')) return value;
    final StringBuffer out = StringBuffer();
    for (int i = 0; i < value.length; i++) {
      final String char = value[i];
      if (char != '\\' || i + 1 >= value.length) {
        out.write(char);
        continue;
      }
      final String next = value[i + 1];
      if (next == 'n') {
        out.write('\n');
        i++;
      } else if (next == 'r') {
        out.write('\r');
        i++;
      } else if (next == 'c') {
        out.write(':');
        i++;
      } else if (next == '\\') {
        out.write('\\');
        i++;
      } else {
        // Séquence inconnue : gardée telle quelle, sans erreur.
        out.write(char);
      }
    }
    return out.toString();
  }
}

/// Découpe le flux de texte d'un WebSocket en trames STOMP.
///
/// Une trame peut arriver en plusieurs morceaux, plusieurs trames dans un seul
/// morceau, et le serveur envoie des fins de ligne seules comme battements de
/// cœur : elles sont ignorées. L'en-tête `content-length` n'est pas utilisé
/// (il compte des octets) : le corps finit au premier octet nul.
class StompFrameDecoder {
  /// Crée un décodeur ; [maxBufferLength] borne le texte gardé en attente.
  StompFrameDecoder({this.maxBufferLength = 1 << 20});

  /// Taille maximale du texte en attente d'une trame complète.
  final int maxBufferLength;

  /// Vrai si le dernier [add] a dépassé [maxBufferLength] : le tampon a été
  /// vidé et la connexion ne peut plus être suivie.
  bool overflowed = false;

  String _buffer = '';

  static final RegExp _headerEnd = RegExp(r'\r?\n\r?\n');
  static final RegExp _lineBreak = RegExp(r'\r?\n');
  static final RegExp _leadingBreaks = RegExp(r'^[\r\n]+');

  /// Ajoute [chunk] et rend les trames complètes qu'il termine.
  List<StompFrame> add(String chunk) {
    overflowed = false;
    _buffer += chunk;
    if (_buffer.length > maxBufferLength) {
      _buffer = '';
      overflowed = true;
      return <StompFrame>[];
    }
    final List<StompFrame> frames = <StompFrame>[];
    while (true) {
      _buffer = _buffer.replaceFirst(_leadingBreaks, '');
      final int end = _buffer.indexOf('\u0000');
      if (end < 0) break;
      final String raw = _buffer.substring(0, end);
      _buffer = _buffer.substring(end + 1);
      final StompFrame? frame = _parse(raw);
      if (frame != null) frames.add(frame);
    }
    return frames;
  }

  StompFrame? _parse(String raw) {
    final Match? split = _headerEnd.firstMatch(raw);
    final String head = split == null ? raw : raw.substring(0, split.start);
    final String body = split == null ? '' : raw.substring(split.end);
    final List<String> lines = head.split(_lineBreak);
    final String command = lines.first.trim();
    if (command.isEmpty) return null;
    final bool escaped = command != 'CONNECT' && command != 'CONNECTED';
    final Map<String, String> headers = <String, String>{};
    for (final String line in lines.skip(1)) {
      final int colon = line.indexOf(':');
      if (colon <= 0) continue;
      final String name = line.substring(0, colon);
      final String value = line.substring(colon + 1);
      // STOMP 1.2 : si un en-tête est répété, la première valeur compte.
      headers.putIfAbsent(
        escaped ? StompFrame._unescape(name) : name,
        () => escaped ? StompFrame._unescape(value) : value,
      );
    }
    return StompFrame(command, headers: headers, body: body);
  }
}
