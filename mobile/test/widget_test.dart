import 'package:shared_preferences/shared_preferences.dart';
import 'package:em_linha/main.dart';
import 'package:em_linha/transit.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/material.dart';

class Source implements Transit {
  bool fail = false;
  int calls = 0;
  @override
  Future<List<Line>> lines() async {
    calls++;
    if (fail) throw Exception();
    return [
      for (final name in ['Sul', 'Norte'])
        (id: name, name: name, source: 'teste'),
    ];
  }

  @override
  Future<List<Vehicle>> vehicles(Line line) async => line.id == 'Sul'
      ? [
          (
            id: 'A',
            trip: 't',
            mode: 'Autocarro',
            next: null,
            lat: 38.0,
            lon: -9.0,
            observed: DateTime.now(),
          ),
        ]
      : [];
}

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));
  testWidgets('seleção, ausência de posições e atualização', (t) async {
    final api = Source();
    await t.pumpWidget(EmLinha(api));
    await t.pumpAndSettle();
    expect(find.text('Veículo A'), findsOneWidget);
    await t.tap(find.text('Pesquisar').first);
    await t.pumpAndSettle();
    await t.tap(find.text('Norte · teste').last);
    await t.pumpAndSettle();
    expect(find.text('Sem posições recentes.'), findsOneWidget);
    await t.pump(const Duration(seconds: 20));
    await t.pumpAndSettle();
    expect(api.calls, 3);
    await t.pumpWidget(const SizedBox());
  });
  testWidgets('recupera de falha', (t) async {
    final api = Source()..fail = true;
    await t.pumpWidget(EmLinha(api));
    await t.pumpAndSettle();
    api.fail = false;
    await t.tap(find.text('Tentar novamente'));
    await t.pumpAndSettle();
    expect(find.text('Veículo A'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
  });
}
