import 'dart:io';

import 'package:copymanga_flutter/settings.dart';
import 'package:copymanga_flutter/settings_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  testWidgets('设置页首屏即有「我的下载」入口', (tester) async {
    SharedPreferences.setMockInitialValues({});
    await AppSettings.init();
    await tester.pumpWidget(const MaterialApp(home: SettingsPage()));
    await tester.pump();
    expect(find.text('我的下载').hitTestable(), findsOneWidget);
  });

  test('网页脚本不再注入设置入口', () {
    final js = File('assets/js/i.js').readAsStringSync();
    expect(js.contains('_app_cfg'), isFalse);
    expect(js.contains('openSettings'), isFalse);
  });
}
