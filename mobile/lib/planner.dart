import 'dart:async';
import 'package:flutter/material.dart';
import 'package:geolocator/geolocator.dart';
import 'preferences.dart';
import 'transit.dart';
import 'reminder.dart';

String clock(DateTime t) => t.toLocal().toString().substring(11, 16);
String countdown(DateTime t) {
  final m = (t.difference(DateTime.now()).inSeconds / 60).ceil();
  return m < 0
      ? 'Passou'
      : m == 0
      ? 'Agora'
      : '$m min';
}

Future<(double, double)> locate() async {
  var p = await Geolocator.checkPermission();
  if (p == LocationPermission.denied) p = await Geolocator.requestPermission();
  if (![LocationPermission.always, LocationPermission.whileInUse].contains(p))
    throw StateError('GPS');
  final pos = await Geolocator.getCurrentPosition(
    locationSettings: const LocationSettings(timeLimit: Duration(seconds: 12)),
  );
  return (pos.latitude, pos.longitude);
}

class TripPanel extends StatefulWidget {
  final Planner api;
  final String source;
  final Future<(double, double)> Function() gps;
  final bool demo;
  const TripPanel(
    this.api,
    this.source, {
    super.key,
    this.gps = locate,
    this.demo = false,
  });
  @override
  State<TripPanel> createState() => _TripPanelState();
}

class _TripPanelState extends State<TripPanel> {
  List<Stop> stops = [];
  List<Ride> rides = [];
  Stop? from, to;
  bool busy = false, failed = false;
  final saved = <String>{};
  final reminder = Reminder();
  int version = 0;
  late final Timer timer;
  String get key => 'destinations.${widget.source}';
  @override
  void initState() {
    super.initState();
    load();
    timer = Timer.periodic(const Duration(seconds: 20), (_) {
      if (!busy && from != null) load();
    });
  }

  @override
  void dispose() {
    timer.cancel();
    super.dispose();
  }

  Future<void> load() async {
    final token = ++version;
    setState(() {
      busy = true;
      failed = false;
    });
    try {
      if (stops.isEmpty) {
        final list = await widget.api.stops(widget.source);
        final prefs = await preferences();
        if (!mounted || token != version) return;
        stops = list;
        saved.addAll(prefs?.getStringList(key) ?? []);
      }
      final results = from == null
          ? <Ride>[]
          : await widget.api.trips(widget.source, from!.id, to?.id);
      if (mounted && token == version) {
        final delayed = results
            .where(
              (r) =>
                  r.delay > 0 &&
                  !rides.any(
                    (old) =>
                        old.name == r.name &&
                        old.destination == r.destination &&
                        old.delay >= r.delay,
                  ),
            )
            .firstOrNull;
        if (delayed != null && rides.isNotEmpty)
          message('${delayed.name} · atraso de ${delayed.delay} min');
        rides = results;
      }
    } catch (_) {
      if (mounted && token == version) {
        failed = true;
        rides = [];
      }
    } finally {
      if (mounted && token == version) setState(() => busy = false);
    }
  }

  void message(String text) {
    if (mounted)
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> pick(bool origin, {bool nearby = false}) async {
    var choices = stops.where((s) => s != (origin ? to : from)).toList();
    final distances = <String, int>{};
    if (nearby) {
      try {
        final pos = await widget.gps();
        for (final s in choices) {
          distances[s.id] = Geolocator.distanceBetween(
            pos.$1,
            pos.$2,
            s.lat,
            s.lon,
          ).round();
        }
        choices.sort((a, b) => distances[a.id]!.compareTo(distances[b.id]!));
      } catch (_) {
        message('Localização indisponível. Escolha uma paragem.');
      }
    } else {
      choices.sort(
        (a, b) => saved.contains(a.id) == saved.contains(b.id)
            ? a.name.compareTo(b.name)
            : saved.contains(a.id)
            ? -1
            : 1,
      );
    }
    if (!mounted) return;
    String query = '';
    final chosen = await showModalBottomSheet<Stop>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) {
          final list = choices
              .where((s) => s.name.toLowerCase().contains(query))
              .toList();
          return Padding(
            padding: EdgeInsets.only(
              bottom: MediaQuery.viewInsetsOf(ctx).bottom,
            ),
            child: SizedBox(
              height: 480,
              child: Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.all(18),
                    child: TextField(
                      decoration: const InputDecoration(
                        hintText: 'Pesquisar paragem',
                        prefixIcon: Icon(Icons.search),
                      ),
                      onChanged: (v) =>
                          update(() => query = v.trim().toLowerCase()),
                    ),
                  ),
                  if (list.isEmpty) const Text('Sem paragens disponíveis'),
                  Expanded(
                    child: ListView.builder(
                      itemCount: list.length,
                      itemBuilder: (ctx, i) {
                        final s = list[i];
                        return ListTile(
                          title: Text(s.name),
                          subtitle: Text(
                            distances.containsKey(s.id)
                                ? '${distances[s.id]} m em linha reta'
                                : s.id,
                          ),
                          onTap: () => Navigator.pop(ctx, s),
                          trailing: IconButton(
                            tooltip: 'Guardar destino',
                            icon: Icon(
                              saved.contains(s.id)
                                  ? Icons.star
                                  : Icons.star_border,
                            ),
                            onPressed: () async {
                              update(() {
                                if (!saved.add(s.id)) saved.remove(s.id);
                              });
                              await (await preferences())?.setStringList(
                                key,
                                saved.toList(),
                              );
                            },
                          ),
                        );
                      },
                    ),
                  ),
                ],
              ),
            ),
          );
        },
      ),
    );
    if (!mounted || chosen == null) return;
    if (origin) {
      from = chosen;
    } else {
      to = chosen;
    }
    rides = [];
    load();
  }

  Future<void> notify(Ride r) async {
    if (widget.demo) {
      message(
        'Demonstração · aviso às ${clock(r.arrival.subtract(const Duration(minutes: 2)))} no telemóvel.',
      );
      return;
    }
    try {
      await reminder.schedule(r);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: const Text(
            'Aviso agendado para cerca de 2 min antes da chegada. Substitui o anterior.',
          ),
          action: SnackBarAction(label: 'Anular', onPressed: reminder.cancel),
        ),
      );
    } catch (_) {
      message(
        'Verifique a permissão de notificações e se faltam mais de 2 minutos.',
      );
    }
  }

  @override
  Widget build(BuildContext context) => ListView(
    padding: const EdgeInsets.fromLTRB(18, 12, 18, 24),
    children: [
      Text(
        'Planear viagem',
        style: Theme.of(
          context,
        ).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w800),
      ),
      Text('${widget.source} · Viagens diretas'),
      const SizedBox(height: 14),
      Card(
        margin: EdgeInsets.zero,
        child: Column(
          children: [
            ListTile(
              leading: const Icon(Icons.trip_origin),
              title: Text(from?.name ?? 'Escolher origem'),
              onTap: () => pick(true),
              trailing: IconButton(
                tooltip: 'Paragens próximas',
                onPressed: () => pick(true, nearby: true),
                icon: const Icon(Icons.my_location),
              ),
            ),
            const Divider(height: 1, indent: 54),
            ListTile(
              leading: const Icon(Icons.place_outlined),
              title: Text(to?.name ?? 'Escolher destino'),
              onTap: () => pick(false),
              trailing: to == null
                  ? null
                  : IconButton(
                      tooltip: 'Limpar destino',
                      icon: const Icon(Icons.close),
                      onPressed: () {
                        to = null;
                        rides = [];
                        load();
                      },
                    ),
            ),
          ],
        ),
      ),
      const SizedBox(height: 16),
      if (saved.isNotEmpty)
        Wrap(
          spacing: 6,
          children: [
            for (final s in stops.where(
              (s) => saved.contains(s.id) && s != from,
            ))
              ActionChip(
                avatar: const Icon(Icons.star, size: 16),
                label: Text(s.name),
                onPressed: () {
                  to = s;
                  rides = [];
                  load();
                },
              ),
          ],
        ),
      if (busy) const LinearProgressIndicator(),
      if (failed)
        TextButton(
          onPressed: load,
          child: const Text('Erro de ligação · tentar novamente'),
        )
      else if (!busy && stops.isEmpty)
        const Text('Sem paragens publicadas nesta rede.')
      else if (from == null)
        const Text(
          'Escolha uma origem para ver as próximas partidas. A estrela guarda a paragem nos favoritos.',
        )
      else ...[
        Text(
          to == null ? 'Próximas partidas' : 'Viagens disponíveis',
          style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 18),
        ),
        if (!busy && rides.isEmpty)
          const Text('Sem serviço direto nas próximas 24 horas.'),
        for (final r in rides)
          Card(
            margin: const EdgeInsets.only(top: 10),
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(switch (r.mode) {
                        'Metro' => Icons.subway,
                        'Comboio' => Icons.train,
                        _ => Icons.directions_bus,
                      }),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          '${r.mode}  ${r.name}',
                          style: const TextStyle(fontWeight: FontWeight.w800),
                        ),
                      ),
                      Text(
                        countdown(r.departure),
                        style: const TextStyle(
                          fontSize: 19,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ],
                  ),
                  Text('${clock(r.departure)} → ${r.destination}'),
                  Text(r.live ? 'Previsão do operador' : 'Horário programado'),
                  if (r.delay > 0)
                    Text(
                      'Atraso de ${r.delay} min',
                      style: TextStyle(
                        color: Theme.of(context).colorScheme.error,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  if (to != null)
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            'Chegada ${r.arrivalLive ? "prevista" : "programada"} ${clock(r.arrival)} · ${countdown(r.arrival)}',
                          ),
                        ),
                        IconButton(
                          tooltip: 'Avisar antes de sair',
                          icon: const Icon(Icons.notifications_active_outlined),
                          onPressed: () => notify(r),
                        ),
                      ],
                    ),
                ],
              ),
            ),
          ),
        if (to != null)
          const Text(
            'O aviso usa a hora de chegada indicada ao ativar. Pode sofrer atrasos do sistema e não acompanha alterações posteriores.',
          ),
      ],
    ],
  );
}
