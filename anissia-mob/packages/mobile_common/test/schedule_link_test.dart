import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mobile_common/src/native_platform.dart';
import 'package:mobile_common/src/schedule_link.dart';

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  final calls = <MethodCall>[];
  late Future<Object?> Function(MethodCall call) respond;

  setUp(() {
    calls.clear();
    respond = (_) async => true;
    binding.defaultBinaryMessenger.setMockMethodCallHandler(
      NativePlatform.channel,
      (call) async {
        calls.add(call);
        return respond(call);
      },
    );
  });

  tearDown(() {
    binding.defaultBinaryMessenger.setMockMethodCallHandler(
      NativePlatform.channel,
      null,
    );
  });

  Future<void> open(WidgetTester tester, Uri uri) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () =>
                  openScheduleLink(context, uri, platform: NativePlatform()),
              child: const Text('편성표 보기'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('편성표 보기'));
    await tester.pumpAndSettle();
  }

  for (final version in ['2015', '2026']) {
    testWidgets('$version opens the installed app only after confirmation', (
      tester,
    ) async {
      final uri = Uri.parse(
        'https://anissia.net/schedule/$version/?view=x#custom-theme',
      );
      await open(tester, uri);
      expect(find.text('앱에서 여시겠습니까?'), findsOneWidget);
      expect(calls.map((call) => call.method), ['canOpenSchedule']);
      await tester.tap(find.text('앱에서 열기'));
      await tester.pumpAndSettle();
      expect(calls.map((call) => call.method), [
        'canOpenSchedule',
        'openSchedule',
      ]);
      for (final call in calls) {
        expect(call.arguments, {'url': uri.toString()});
      }
    });
  }

  final uri = Uri.parse('https://anissia.net/schedule/2026');

  testWidgets('uninstalled app opens the browser without a prompt', (
    tester,
  ) async {
    respond = (call) async => call.method != 'canOpenSchedule';
    await open(tester, uri);
    expect(find.byType(AlertDialog), findsNothing);
    expect(calls.map((call) => call.method), [
      'canOpenSchedule',
      'openBrowser',
    ]);
  });

  testWidgets('web choice skips app launch', (tester) async {
    await open(tester, uri);
    await tester.tap(find.text('웹에서 열기'));
    await tester.pumpAndSettle();
    expect(calls.map((call) => call.method), [
      'canOpenSchedule',
      'openBrowser',
    ]);
  });

  testWidgets('dismissing the prompt keeps the current page', (tester) async {
    await open(tester, uri);
    await tester.tapAt(const Offset(10, 10));
    await tester.pumpAndSettle();
    expect(find.byType(AlertDialog), findsNothing);
    expect(calls.map((call) => call.method), ['canOpenSchedule']);
  });

  for (final failure in [false, PlatformException(code: 'unavailable')]) {
    testWidgets('app launch failure ($failure) falls back to the browser', (
      tester,
    ) async {
      respond = (call) async {
        if (call.method != 'openSchedule') return true;
        if (failure is Exception) throw failure;
        return failure;
      };
      await open(tester, uri);
      await tester.tap(find.text('앱에서 열기'));
      await tester.pumpAndSettle();
      expect(calls.map((call) => call.method), [
        'canOpenSchedule',
        'openSchedule',
        'openBrowser',
      ]);
    });
  }

  for (final failure in [
    PlatformException(code: 'unavailable'),
    MissingPluginException(),
  ]) {
    testWidgets('failed installation check ($failure) uses the browser', (
      tester,
    ) async {
      respond = (call) async {
        if (call.method == 'canOpenSchedule') throw failure;
        return true;
      };
      await open(tester, uri);
      expect(find.byType(AlertDialog), findsNothing);
      expect(calls.map((call) => call.method), [
        'canOpenSchedule',
        'openBrowser',
      ]);
    });
  }

  testWidgets('browser launch failure is reported', (tester) async {
    respond = (_) async => false;
    await open(tester, uri);
    expect(find.text('편성표를 열지 못했어요.'), findsOneWidget);
  });

  testWidgets('disposed screen does not prompt or launch another app', (
    tester,
  ) async {
    final available = Completer<bool>();
    respond = (_) => available.future;
    await open(tester, uri);
    await tester.pumpWidget(const SizedBox());
    available.complete(true);
    await tester.pumpAndSettle();
    expect(calls.map((call) => call.method), ['canOpenSchedule']);
    expect(tester.takeException(), isNull);
  });
}
