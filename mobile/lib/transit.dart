import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';

typedef Line = ({String id, String source, String name});
typedef Vehicle = ({
  String id,
  double lat,
  double lon,
  DateTime observed,
  String trip,
  String mode,
  Passage? next,
});
typedef Passage = ({Stop stop, DateTime? arrival, bool live});
Passage? passage(Object? value) {
  if (value is! Map<String, dynamic>) return null;
  final s = value['stop'] as Map<String, dynamic>;
  return (
    stop: (
      id: s['id'] as String,
      name: s['name'] as String,
      lat: (s['lat'] as num).toDouble(),
      lon: (s['lon'] as num).toDouble(),
    ),
    arrival: DateTime.tryParse(value['arrival']?.toString() ?? '')?.toLocal(),
    live: value['live'] == true,
  );
}

abstract interface class Transit {
  Future<List<Line>> lines();
  Future<List<Vehicle>> vehicles(Line line);
}

class Api implements Transit, Planner {
  @override
  Future<List<Stop>> stops(String source) async => [
    for (final r in await _read('/api/stops', {'source': source}))
      (
        id: r['id'] as String,
        name: r['name'] as String,
        lat: (r['lat'] as num).toDouble(),
        lon: (r['lon'] as num).toDouble(),
      ),
  ];
  @override
  Future<List<Ride>> trips(String source, String from, String? to) async => [
    for (final r in await _read('/api/journeys', {
      'source': source,
      'from': from,
      if (to != null) 'to': to,
    }))
      (
        name: r['name'] as String,
        mode: r['mode'] as String,
        destination: r['destination'] as String,
        departure: DateTime.parse(r['departure'] as String).toLocal(),
        arrival: DateTime.parse(r['arrival'] as String).toLocal(),
        live: r['live'] as bool,
        arrivalLive: r['arrivalLive'] == true,
        delay: r['delayMinutes'] as int,
      ),
  ];
  final Uri base;
  Api(this.base);
  Future<List<Map<String, dynamic>>> _read(
    String path, [
    Map<String, String>? params,
  ]) async {
    if (base.scheme != 'https' && !(kDebugMode && base.scheme == 'http')) {
      throw const FormatException('Configure API_URL');
    }
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 5);
    try {
      final request = await client.getUrl(
        base.resolve(path).replace(queryParameters: params),
      );
      request.followRedirects = false;
      final response = await request.close().timeout(
        const Duration(seconds: 8),
      );
      if (response.statusCode != 200)
        throw HttpException('HTTP ${response.statusCode}');
      final data = await response
          .transform(utf8.decoder)
          .join()
          .timeout(const Duration(seconds: 8));
      return (jsonDecode(data) as List).cast<Map<String, dynamic>>();
    } finally {
      client.close(force: true);
    }
  }

  @override
  Future<List<Line>> lines() async => [
    for (final r in await _read('/api/lines'))
      (
        id: r['id'] as String,
        source: r['source'] as String,
        name: r['name'] as String,
      ),
  ];
  @override
  Future<List<Vehicle>> vehicles(Line line) async => [
    for (final r in await _read('/api/vehicles', {
      'source': line.source,
      'line': line.id,
    }))
      (
        id: r['id'] as String,
        lat: (r['lat'] as num).toDouble(),
        lon: (r['lon'] as num).toDouble(),
        trip: r['trip'] as String? ?? '',
        mode: r['mode'] as String? ?? 'Veículo',
        next: passage(r['next']),
        observed: DateTime.parse(r['observed'] as String).toLocal(),
      ),
  ];
}

typedef Stop = ({String id, String name, double lat, double lon});
typedef Ride = ({
  String name,
  String destination,
  String mode,
  DateTime departure,
  DateTime arrival,
  bool live,
  bool arrivalLive,
  int delay,
});

abstract interface class Planner {
  Future<List<Stop>> stops(String source);
  Future<List<Ride>> trips(String source, String from, String? to);
}
