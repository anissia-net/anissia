import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native_platform.dart';

Future<void> openScheduleLink(
  BuildContext context,
  Uri uri, {
  required NativePlatform platform,
}) async {
  var available = false;
  try {
    available = await platform.canOpenSchedule(uri);
  } on PlatformException catch (_) {
  } on MissingPluginException catch (_) {
  }
  if (!context.mounted) return;

  if (available) {
    final openApp = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('애니편성표'),
        content: const Text('앱에서 여시겠습니까?'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('웹에서 열기'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('앱에서 열기'),
          ),
        ],
      ),
    );
    if (!context.mounted || openApp == null) return;
    if (openApp) {
      try {
        if (await platform.openSchedule(uri)) return;
      } on PlatformException catch (_) {
      } on MissingPluginException catch (_) {
      }
    }
  }
  if (!context.mounted) return;

  try {
    if (await platform.openBrowser(uri)) return;
  } catch (_) {
  }
  if (context.mounted) {
    ScaffoldMessenger.of(context)
        .showSnackBar(const SnackBar(content: Text('편성표를 열지 못했어요.')));
  }
}
