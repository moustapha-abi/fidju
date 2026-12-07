import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('StompFrame.encode', () {
    test('commande, en-têtes, ligne vide, corps et octet nul', () {
      const StompFrame frame = StompFrame(
        'SUBSCRIBE',
        headers: <String, String>{'id': 'sub-0', 'destination': '/topic/rides/1/status'},
      );

      expect(
        frame.encode(),
        'SUBSCRIBE\nid:sub-0\ndestination:/topic/rides/1/status\n\n\u0000',
      );
    });

    test('les en-têtes sont échappés, sauf pour CONNECT', () {
      const StompFrame sub = StompFrame(
        'SUBSCRIBE',
        headers: <String, String>{'a:b': 'x\\y\nz'},
      );
      const StompFrame connect = StompFrame(
        'CONNECT',
        headers: <String, String>{'Authorization': 'Bearer a.b.c'},
      );

      expect(sub.encode(), 'SUBSCRIBE\na\\cb:x\\\\y\\nz\n\n\u0000');
      expect(connect.encode(), 'CONNECT\nAuthorization:Bearer a.b.c\n\n\u0000');
    });
  });

  group('StompFrameDecoder', () {
    test('lit une trame MESSAGE avec son corps', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      final List<StompFrame> frames = decoder.add(
        'MESSAGE\nsubscription:sub-0\ndestination:/topic/x\n\n{"a":1}\u0000',
      );

      expect(frames, hasLength(1));
      expect(frames.single.command, 'MESSAGE');
      expect(frames.single.headers['subscription'], 'sub-0');
      expect(frames.single.body, '{"a":1}');
    });

    test('une trame coupée en plusieurs morceaux est rendue une fois complète', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      expect(decoder.add('MESSAGE\nsubscri'), isEmpty);
      expect(decoder.add('ption:sub-0\n\n{"a"'), isEmpty);
      final List<StompFrame> frames = decoder.add(':1}\u0000');

      expect(frames.single.headers['subscription'], 'sub-0');
      expect(frames.single.body, '{"a":1}');
    });

    test('plusieurs trames dans un morceau, battements de cœur ignorés', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      final List<StompFrame> frames = decoder.add(
        '\nCONNECTED\nversion:1.2\n\n\u0000\n\r\nERROR\nmessage:TOKEN_EXPIRED\n\n\u0000\n',
      );

      expect(frames.map((StompFrame f) => f.command), <String>['CONNECTED', 'ERROR']);
      expect(frames.last.headers['message'], 'TOKEN_EXPIRED');
    });

    test('un battement de cœur seul ne donne aucune trame', () {
      expect(StompFrameDecoder().add('\n'), isEmpty);
    });

    test('fins de ligne CRLF et échappements des en-têtes', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      final List<StompFrame> frames = decoder.add(
        'ERROR\r\nmessage:a\\cb\\nc\\\\d\r\n\r\ncorps\u0000',
      );

      expect(frames.single.headers['message'], 'a:b\nc\\d');
      expect(frames.single.body, 'corps');
    });

    test('un en-tête répété garde sa première valeur', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      final List<StompFrame> frames = decoder.add('MESSAGE\nk:premier\nk:second\n\n\u0000');

      expect(frames.single.headers['k'], 'premier');
    });

    test('un tampon qui dépasse le plafond est vidé et signalé', () {
      final StompFrameDecoder decoder = StompFrameDecoder(maxBufferLength: 50);

      expect(decoder.add('MESSAGE\n${'x' * 60}'), isEmpty);
      expect(decoder.overflowed, isTrue);
      final List<StompFrame> frames = decoder.add('ERROR\n\n\u0000');
      expect(decoder.overflowed, isFalse);
      expect(frames.single.command, 'ERROR');
    });

    test('CONNECTED n\'est pas désechappé', () {
      final StompFrameDecoder decoder = StompFrameDecoder();

      final List<StompFrame> frames = decoder.add('CONNECTED\nserver:a\\cb\n\n\u0000');

      expect(frames.single.headers['server'], 'a\\cb');
    });
  });

  group('StompEnvelope.tryParse', () {
    test('lit type, messageId, sentAt et data', () {
      final StompEnvelope? envelope = StompEnvelope.tryParse(
        '{"type":"RIDE_UPDATED","messageId":"m-1","sentAt":"2026-12-07T09:14:03Z","data":{"revision":3}}',
      );

      expect(envelope!.type, 'RIDE_UPDATED');
      expect(envelope.messageId, 'm-1');
      expect(envelope.sentAt, DateTime.utc(2026, 12, 7, 9, 14, 3));
      expect(envelope.data, <String, Object?>{'revision': 3});
    });

    test('un corps illisible ou sans type ni messageId est écarté', () {
      expect(StompEnvelope.tryParse('pas du json'), isNull);
      expect(StompEnvelope.tryParse('[]'), isNull);
      expect(StompEnvelope.tryParse('{"messageId":"m"}'), isNull);
      expect(StompEnvelope.tryParse('{"type":"X"}'), isNull);
      expect(StompEnvelope.tryParse('{"type":"X","messageId":""}'), isNull);
    });
  });

  group('stompUrlFor', () {
    test('https devient wss, chemin /ws', () {
      final ApiConfig config = ApiConfig(
        baseUrl: Uri.parse('https://api.fidju.test/api/v1?x=1'),
        debug: false,
      );

      expect(stompUrlFor(config), Uri.parse('wss://api.fidju.test/ws'));
    });

    test('le port est gardé', () {
      final ApiConfig config = ApiConfig(baseUrl: Uri.parse('https://api.test:8443'), debug: false);

      expect(stompUrlFor(config).toString(), 'wss://api.test:8443/ws');
    });

    test('http vers un hôte local, en debug : ws', () {
      final ApiConfig config = ApiConfig(baseUrl: Uri.parse('http://10.0.2.2:8080'), debug: true);

      expect(stompUrlFor(config).toString(), 'ws://10.0.2.2:8080/ws');
    });

    test('http hors debug ou vers un hôte public est refusé', () {
      expect(
        () => stompUrlFor(ApiConfig(baseUrl: Uri.parse('http://10.0.2.2:8080'), debug: false)),
        throwsA(isA<ApiConfigException>()),
      );
      expect(
        () => stompUrlFor(ApiConfig(baseUrl: Uri.parse('http://api.test'), debug: true)),
        throwsA(isA<ApiConfigException>()),
      );
    });
  });
}
