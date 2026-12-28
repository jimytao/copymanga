import 'package:copymanga_flutter/url_manager.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _current = 'https://www.copy3000.com';
const _other = 'https://www.copy5000.com';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() async {
    SharedPreferences.setMockInitialValues({'active_url': _current});
    UrlManager.manualMode = false;
    UrlManager.failedOverTo.value = null;
    await UrlManager.bootstrap();
  });

  /// [respond] 收到源站与该源站第几次被请求，返回是否可用
  Future<String> probe(bool Function(String host, int nth) respond) {
    final seen = <String, int>{};
    return http.runWithClient(
      UrlManager.probe,
      () => MockClient((req) async {
        final host = '${req.url.scheme}://${req.url.host}';
        final nth = seen[host] = (seen[host] ?? 0) + 1;
        return respond(host, nth)
            ? http.Response('<title>copymanga</title>', 200)
            : http.Response('blocked', 503);
      }),
    );
  }

  test('当前源失效时换到可用源，并通知浏览页重新加载', () async {
    expect(await probe((h, _) => h == _other), _other);
    expect(UrlManager.failedOverTo.value, _other);
  });

  test('当前源只是偶发失败一次时不换源', () async {
    expect(
      await probe((h, n) => h == _other || (h == _current && n > 1)),
      _current,
    );
    expect(UrlManager.failedOverTo.value, isNull);
  });

  test('手动模式即使所选源失效也不擅自更换', () async {
    await UrlManager.setManualUrl(_current);
    expect(await probe((h, _) => h == _other), _current);
    expect(UrlManager.failedOverTo.value, isNull);
  });
}
