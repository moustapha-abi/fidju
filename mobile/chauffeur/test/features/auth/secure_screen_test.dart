import 'package:chauffeur/features/auth/secure_screen.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const MethodChannel channel = MethodChannel('sn.fidju.chauffeur/secure_screen');
  late List<Object?> sent;

  setUp(() {
    sent = <Object?>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (MethodCall call) async {
      sent.add(call.arguments);
      return null;
    });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  test('deux écrans de connexion qui se succèdent : la protection reste posée jusqu’au dernier', () async {
    const MethodChannelSecureScreen screen = MethodChannelSecureScreen();
    await screen.setSecure(secure: true); // ancien écran
    await screen.setSecure(secure: true); // nouvel écran, construit avant la destruction de l'ancien
    await screen.setSecure(secure: false); // destruction de l'ancien
    expect(sent, <Object?>[true], reason: 'le drapeau n’est pas retiré tant qu’un écran le demande');
    await screen.setSecure(secure: false); // destruction du nouveau
    expect(sent, <Object?>[true, false]);
  });

  test('un retrait sans pose est sans effet', () async {
    await const MethodChannelSecureScreen().setSecure(secure: false);
    expect(sent, isEmpty);
  });
}
