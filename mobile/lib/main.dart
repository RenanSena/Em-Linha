import 'planner.dart';
import 'preferences.dart';
import 'dart:convert';
import 'city.dart';
import 'dart:async';
import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';
import 'transit.dart';

void main() =>
    runApp(EmLinha(Api(Uri.parse(const String.fromEnvironment('API_URL')))));

class EmLinha extends StatefulWidget {
  final Transit api;
  final Map<String, List<Geo>>? samples;
  const EmLinha(this.api, {super.key, this.samples});
  @override
  State<EmLinha> createState() => _AppState();
}

class _AppState extends State<EmLinha> {
  bool dark = false;
  @override
  void initState() {
    super.initState();
    preferences().then((prefs) {
      if (mounted) setState(() => dark = prefs?.getBool('dark') ?? false);
    });
  }

  @override
  Widget build(BuildContext context) => MaterialApp(
    darkTheme: ThemeData(
      brightness: Brightness.dark,
      fontFamily: 'Manrope',
      colorSchemeSeed: const Color(0xff8679ff),
    ),
    themeMode: dark ? ThemeMode.dark : ThemeMode.light,
    debugShowCheckedModeBanner: false,
    title: 'Em Linha',
    theme: ThemeData(
      fontFamily: 'Manrope',
      colorSchemeSeed: const Color(0xff5038eb),
      scaffoldBackgroundColor: const Color(0xfff3f6f5),
    ),
    home: Board(widget.api, widget.samples, () async {
      setState(() => dark = !dark);
      await (await preferences())?.setBool("dark", dark);
    }),
  );
}

class Board extends StatefulWidget {
  final Transit api;
  final Map<String, List<Geo>>? samples;
  final VoidCallback toggle;
  const Board(this.api, this.samples, this.toggle, {super.key});
  @override
  State<Board> createState() => _BoardState();
}

class _BoardState extends State<Board> {
  int tab = 0;
  final favorites = <String>{};
  String key(Line l) => jsonEncode([l.source, l.id]);
  Future<void> star(Line l) async {
    setState(() {
      if (!favorites.add(key(l))) favorites.remove(key(l));
    });
    await (await preferences())?.setStringList('lines', favorites.toList());
  }

  List<Line> lines = [];
  Line? line;
  List<Vehicle> vehicles = [];
  bool loading = false, failed = false;
  late final Timer timer;
  @override
  void initState() {
    super.initState();
    preferences().then((prefs) {
      if (mounted)
        setState(() => favorites.addAll(prefs?.getStringList('lines') ?? []));
    });
    refresh();
    timer = Timer.periodic(const Duration(seconds: 20), (_) => refresh());
  }

  @override
  void dispose() {
    timer.cancel();
    super.dispose();
  }

  Future<void> refresh() async {
    if (loading) return;
    setState(() {
      loading = true;
      failed = false;
    });
    try {
      final available = await widget.api.lines();
      final selected = available.contains(line) ? line : available.firstOrNull;
      final data = selected == null
          ? <Vehicle>[]
          : await widget.api.vehicles(selected);
      if (!mounted) return;
      lines = available;
      line = selected;
      vehicles = data;
      if (!data.any((v) => v.id == this.selected)) this.selected = null;
    } catch (_) {
      failed = true;
      vehicles = [];
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> openMap(Vehicle v) async {
    try {
      if (await launchUrl(
        Uri.https('www.openstreetmap.org', '/', {
          'mlat': '${v.lat}',
          'mlon': '${v.lon}',
        }),
        mode: LaunchMode.externalApplication,
      ))
        return;
    } catch (_) {}
    if (mounted)
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Não foi possível abrir o mapa.')),
      );
  }

  bool get dark => Theme.of(context).brightness == Brightness.dark;
  Color get paper => dark ? const Color(0xff17182a) : Colors.white;
  Color get ink => dark ? Colors.white : const Color(0xff171934);
  Color get purple => dark ? const Color(0xffab9bff) : const Color(0xff5135e9);

  String? selected;
  Color hue(Line l) => [
    purple,
    Color(0xffda4b1f),
    Color(0xff007e72),
    Color(0xffbd2765),
  ][lines.indexOf(l) % 4];
  TextStyle bold(double size, [Color? color]) => TextStyle(
    fontSize: size,
    color: color ?? ink,
    fontWeight: FontWeight.w800,
    letterSpacing: -.35,
  );
  void choose(Line l) {
    if (loading) return;
    line = l;
    selected = null;
    vehicles = [];
    refresh();
  }

  Future<void> search() async {
    var query = '';
    final result = await showModalBottomSheet<Line>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) {
          final matches = lines
              .where(
                (l) => '${l.name} ${l.source}'.toLowerCase().contains(query),
              )
              .toList();
          return Padding(
            padding: EdgeInsets.only(
              bottom: MediaQuery.viewInsetsOf(ctx).bottom,
            ),
            child: SizedBox(
              height: 430,
              child: Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.all(18),
                    child: TextField(
                      autofocus: true,
                      onChanged: (s) =>
                          update(() => query = s.toLowerCase().trim()),
                      decoration: const InputDecoration(
                        prefixIcon: Icon(Icons.search),
                        hintText: 'Pesquisar linha ou operador',
                      ),
                    ),
                  ),
                  if (matches.isEmpty) const Text('Sem resultados'),
                  Expanded(
                    child: ListView.builder(
                      itemCount: matches.length,
                      itemBuilder: (ctx, i) {
                        final l = matches[i];
                        return ListTile(
                          leading: Icon(
                            Icons.directions_transit,
                            color: hue(l),
                          ),
                          title: Text('${l.name} · ${l.source}'),
                          onTap: () => Navigator.pop(ctx, l),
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
    if (mounted && result != null) choose(result);
  }

  Widget header() => Container(
    color: paper,
    padding: const EdgeInsets.fromLTRB(18, 9, 8, 9),
    child: Row(
      children: [
        Container(
          width: 36,
          height: 36,
          decoration: BoxDecoration(
            color: purple,
            borderRadius: BorderRadius.circular(12),
          ),
          child: const Icon(Icons.route_rounded, color: Colors.white),
        ),
        const SizedBox(width: 9),
        Flexible(
          flex: 5,
          child: FittedBox(
            fit: BoxFit.scaleDown,
            child: Text('Em Linha', maxLines: 1, style: bold(20)),
          ),
        ),
        const SizedBox(width: 8),
        if (widget.samples != null)
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
            decoration: BoxDecoration(
              color: const Color(0xffefecff),
              borderRadius: BorderRadius.circular(20),
            ),
            child: Text('Demo', style: bold(12, const Color(0xff5135e9))),
          ),
        const Spacer(),
        IconButton(
          tooltip: 'Tema',
          onPressed: widget.toggle,
          icon: Icon(
            dark ? Icons.light_mode_outlined : Icons.dark_mode_outlined,
          ),
        ),
        IconButton(
          tooltip: 'Atualizar',
          onPressed: loading ? null : refresh,
          icon: Icon(Icons.refresh_rounded, color: ink),
        ),
      ],
    ),
  );
  Widget map() {
    final color = line == null ? purple : hue(line!);
    if (vehicles.isNotEmpty && !vehicles.any(City.covers))
      return Center(
        child: TextButton.icon(
          onPressed: () => openMap(vehicles.first),
          icon: const Icon(Icons.map_outlined),
          label: const Text('Ver posição no OpenStreetMap'),
        ),
      );
    return City(
      vehicles,
      widget.samples?[line?.id] ?? [],
      color,
      selected,
      (v) => setState(() => selected = v.id),
      () => launchUrl(Uri.parse('https://www.openstreetmap.org/copyright')),
      key: ValueKey(line),
      label: line?.name ?? '',
    );
  }

  Widget panel() {
    final current = line;
    final color = current == null ? purple : hue(current);
    final visible = [
      ...vehicles.where((v) => v.id == selected),
      ...vehicles.where((v) => v.id != selected),
    ];
    return Material(
      color: paper,
      borderRadius: const BorderRadius.vertical(top: Radius.circular(26)),
      clipBehavior: Clip.antiAlias,
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 14, 12, 10),
            child: Row(
              children: [
                Expanded(child: Text('Linhas', style: bold(24))),
                TextButton.icon(
                  onPressed: loading ? null : search,
                  icon: const Icon(Icons.search_rounded, size: 21),
                  label: Text('Pesquisar', style: bold(15, purple)),
                ),
              ],
            ),
          ),
          if (lines.isNotEmpty)
            SizedBox(
              height: 43,
              child: ListView.separated(
                padding: const EdgeInsets.symmetric(horizontal: 18),
                scrollDirection: Axis.horizontal,
                itemCount: lines.length,
                separatorBuilder: (_, i) => const SizedBox(width: 9),
                itemBuilder: (_, i) {
                  final l = lines[i];
                  final active = current == l;
                  return Material(
                    color: active ? hue(l) : hue(l).withValues(alpha: .09),
                    borderRadius: BorderRadius.circular(15),
                    child: InkWell(
                      onTap: () => choose(l),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 15),
                        child: Row(
                          children: [
                            Icon(
                              Icons.directions_transit_rounded,
                              size: 19,
                              color: active ? Colors.white : hue(l),
                            ),
                            const SizedBox(width: 6),
                            Text(
                              l.name,
                              style: bold(16, active ? Colors.white : hue(l)),
                            ),
                          ],
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
          if (loading) const LinearProgressIndicator(minHeight: 2),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(20, 16, 20, 12),
              children: [
                if (failed) ...[
                  const Text('Não foi possível obter dados.'),
                  TextButton(
                    onPressed: refresh,
                    child: const Text('Tentar novamente'),
                  ),
                ] else if (current == null && !loading)
                  const Text('Sem linhas disponíveis.')
                else if (current != null) ...[
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          '${current.name} · ${current.source}',
                          style: bold(17),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                      IconButton(
                        tooltip: 'Guardar linha',
                        onPressed: () => star(current),
                        icon: Icon(
                          favorites.contains(key(current))
                              ? Icons.star
                              : Icons.star_border,
                          color: purple,
                        ),
                      ),
                      Text(
                        '${vehicles.length} ${vehicles.length == 1 ? "veículo" : "veículos"}',
                        style: bold(
                          13,
                          dark ? Colors.white70 : const Color(0xff62697f),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  if (vehicles.isEmpty && !loading)
                    const Text('Sem posições recentes.'),
                  for (final v in visible)
                    Container(
                      decoration: const BoxDecoration(
                        border: Border(
                          top: BorderSide(color: Color(0xffebeef3)),
                        ),
                      ),
                      child: ListTile(
                        contentPadding: EdgeInsets.zero,
                        onTap: () => City.covers(v)
                            ? setState(() => selected = v.id)
                            : openMap(v),
                        leading: CircleAvatar(
                          backgroundColor: selected == v.id
                              ? color
                              : color.withValues(alpha: .09),
                          foregroundColor: selected == v.id
                              ? Colors.white
                              : color,
                          child: const Icon(
                            Icons.directions_bus_rounded,
                            size: 21,
                          ),
                        ),
                        title: Text(
                          'Veículo ${v.id}',
                          style: bold(15),
                          overflow: TextOverflow.ellipsis,
                        ),
                        subtitle: Text(
                          'Posição às ${v.observed.toLocal().toString().substring(11, 19)}',
                          style: TextStyle(
                            fontSize: 13,
                            color: dark
                                ? Colors.white70
                                : const Color(0xff62697f),
                          ),
                        ),
                        trailing: IconButton(
                          tooltip: 'Abrir mapa',
                          onPressed: () => openMap(v),
                          icon: Icon(
                            Icons.north_east_rounded,
                            size: 20,
                            color: ink,
                          ),
                        ),
                      ),
                    ),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: paper,
    bottomNavigationBar: NavigationBar(
      height: 66,
      selectedIndex: tab,
      onDestinationSelected: (i) => setState(() => tab = i),
      destinations: const [
        NavigationDestination(icon: Icon(Icons.map_outlined), label: 'Mapa'),
        NavigationDestination(
          icon: Icon(Icons.alt_route_rounded),
          label: 'Viagens',
        ),
        NavigationDestination(
          icon: Icon(Icons.star_outline),
          label: 'Favoritos',
        ),
      ],
    ),
    body: SafeArea(
      child: Column(
        children: [
          header(),
          Expanded(
            child: tab == 2
                ? ListView(
                    padding: const EdgeInsets.all(20),
                    children: [
                      Text('Linhas favoritas', style: bold(23)),
                      if (!lines.any((l) => favorites.contains(key(l))))
                        const Text(
                          'Use a estrela ao lado da linha para a guardar.',
                        ),
                      for (final l in lines.where(
                        (l) => favorites.contains(key(l)),
                      ))
                        ListTile(
                          title: Text(l.name),
                          subtitle: Text(l.source),
                          leading: Icon(
                            Icons.directions_transit,
                            color: hue(l),
                          ),
                          trailing: IconButton(
                            icon: const Icon(Icons.star),
                            onPressed: () => star(l),
                          ),
                          onTap: () {
                            if (!loading) {
                              tab = 0;
                              choose(l);
                            }
                          },
                        ),
                    ],
                  )
                : tab == 1
                ? line != null && widget.api is Planner
                      ? Center(
                          child: ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 620),
                            child: TripPanel(
                              widget.api as Planner,
                              line!.source,
                              key: ValueKey(line!.source),
                              demo: widget.samples != null,
                            ),
                          ),
                        )
                      : const Center(child: Text('Selecione uma rede no mapa.'))
                : LayoutBuilder(
                    builder: (_, box) {
                      if (box.maxWidth >= 760)
                        return Row(
                          children: [
                            SizedBox(width: 390, child: panel()),
                            Expanded(child: map()),
                          ],
                        );
                      final height = box.maxHeight;
                      if (height < 300) return panel();
                      final split = (height * .51).clamp(95.0, height - 195);
                      return Stack(
                        children: [
                          Positioned(
                            top: 0,
                            left: 0,
                            right: 0,
                            height: split + 20,
                            child: map(),
                          ),
                          Positioned(
                            top: split,
                            left: 0,
                            right: 0,
                            bottom: 0,
                            child: panel(),
                          ),
                        ],
                      );
                    },
                  ),
          ),
        ],
      ),
    ),
  );
}
