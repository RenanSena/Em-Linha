import 'package:flutter/foundation.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';
import 'package:timezone/timezone.dart' as tz;
import 'transit.dart';

class Reminder {
  final plugin = FlutterLocalNotificationsPlugin();
  static const id = 732;
  Future<void> schedule(Ride ride) async {
    if (kIsWeb) throw UnsupportedError('mobile');
    final when = ride.arrival.subtract(const Duration(minutes: 2));
    if (!when.isAfter(DateTime.now())) throw StateError('too late');
    await plugin.initialize(
      const InitializationSettings(
        android: AndroidInitializationSettings('@mipmap/ic_launcher'),
        iOS: DarwinInitializationSettings(),
      ),
    );
    final android = plugin
        .resolvePlatformSpecificImplementation<
          AndroidFlutterLocalNotificationsPlugin
        >();
    final ios = plugin
        .resolvePlatformSpecificImplementation<
          IOSFlutterLocalNotificationsPlugin
        >();
    if (android != null &&
        await android.requestNotificationsPermission() != true)
      throw StateError('permission');
    if (ios != null &&
        await ios.requestPermissions(alert: true, sound: true) != true)
      throw StateError('permission');
    await plugin.zonedSchedule(
      id,
      'Prepare a saída',
      '${ride.name} · ${ride.destination}',
      tz.TZDateTime.from(when, tz.UTC),
      const NotificationDetails(
        android: AndroidNotificationDetails(
          'arrival',
          'Avisos de saída',
          importance: Importance.high,
          priority: Priority.high,
        ),
        iOS: DarwinNotificationDetails(),
      ),
      androidScheduleMode: AndroidScheduleMode.inexactAllowWhileIdle,
    );
  }

  Future<void> cancel() => plugin.cancel(id);
}
