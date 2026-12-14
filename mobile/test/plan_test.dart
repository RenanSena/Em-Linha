import 'package:em_linha/main.dart';
import 'package:em_linha/planner.dart';
import 'package:em_linha/transit.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'widget_test.dart' show Source;

class Schedule implements Planner {
  @override
  Future<List<Stop>> stops(String source) async => [
    for (final id in ['A', 'B'])
      (id: id, name: 'Paragem $id', lat: 38.0, lon: -9.0),
  ];
  @override
  Future<List<Ride>> trips(String source, String from, String? to) async => [
    (
      name: 'V',
      mode: 'Metro',
      destination: 'Destino',
      departure: DateTime.now().add(const Duration(minutes: 6)),
      arrival: DateTime.now().add(const Duration(minutes: 21)),
      live: true,
      arrivalLive: false,
      delay: 4,
    ),
  ];
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));
  testWidgets('favoritos e modo escuro', (t) async {
    await t.pumpWidget(EmLinha(Source()));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Guardar linha'));
    await t.pumpAndSettle();
    await t.tap(find.text('Favoritos'));
    await t.pumpAndSettle();
    expect(find.text('Sul'), findsOneWidget);
    await t.tap(find.byTooltip('Tema'));
    await t.pumpAndSettle();
    expect(
      t.widget<MaterialApp>(find.byType(MaterialApp)).themeMode,
      ThemeMode.dark,
    );
    await t.pumpWidget(const SizedBox());
  });
  testWidgets('GPS recusado, origem manual, previsão, destino e aviso', (
    t,
  ) async {
    await t.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: TripPanel(
            Schedule(),
            'rede',
            gps: () async => throw StateError('denied'),
            demo: true,
          ),
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Paragens próximas'));
    await t.pumpAndSettle();
    await t.tap(find.text('Paragem A'));
    await t.pumpAndSettle();
    expect(find.text('Atraso de 4 min'), findsOneWidget);
    await t.tap(find.text('Escolher destino'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Guardar destino'));
    await t.pumpAndSettle();
    expect(
      (await SharedPreferences.getInstance()).getStringList(
        'destinations.rede',
      ),
      ['B'],
    );
    await t.tap(find.text('Paragem B'));
    await t.pumpAndSettle();
    expect(find.byTooltip('Avisar antes de sair'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
  });
}
