import 'package:shared_preferences/shared_preferences.dart';

/// Local preferences are optional. A storage failure must not block journeys.
Future<SharedPreferences?> preferences() async {
  try {
    return await SharedPreferences.getInstance();
  } catch (_) {
    return null;
  }
}
