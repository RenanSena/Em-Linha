import 'package:geolocator/geolocator.dart';
import 'planner.dart';
import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'transit.dart';

typedef Geo = (double, double);
Offset project(Geo p) {
  final a = math.tan(p.$1 * math.pi / 180);
  return Offset(
    8192 * (180 + p.$2) / 360 - 3888,
    4096 * (1 - math.log(a + math.sqrt(1 + a * a)) / math.pi) - 3139,
  );
}

Geo coords(Vehicle v) => (v.lat, v.lon);
double metres(Geo a, Geo b) =>
    Geolocator.distanceBetween(a.$1, a.$2, b.$1, b.$2);
String distanceText(double m) => m < 1000
    ? '${m.round()} m'
    : '${(m / 1000).toStringAsFixed(1).replaceFirst(".", ",")} km';
bool canAnimate(Vehicle a, Vehicle b) {
  final seconds = b.observed.difference(a.observed).inMilliseconds / 1000;
  return a.id == b.id &&
      a.trip == b.trip &&
      seconds > 0 &&
      seconds <= 45 &&
      metres(coords(a), coords(b)) <= seconds * 90 + 15;
}

Geo between(Geo a, Geo b, double t) =>
    (a.$1 + (b.$1 - a.$1) * t, a.$2 + (b.$2 - a.$2) * t);

class City extends StatefulWidget {
  final List<Vehicle> vehicles;
  final List<Geo> path;
  final Color color;
  final String? selected;
  final String label;
  final ValueChanged<Vehicle> onPick;
  final VoidCallback attribution;
  const City(
    this.vehicles,
    this.path,
    this.color,
    this.selected,
    this.onPick,
    this.attribution, {
    super.key,
    required this.label,
  });
  static bool covers(Vehicle v) {
    final p = project(coords(v));
    return p.dx.abs() < .8 && p.dy.abs() < .8;
  }

  @override
  State<City> createState() => _CityState();
}

class _CityState extends State<City> with SingleTickerProviderStateMixin {
  late final motion = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1600),
  );
  final starts = <String, Geo>{};
  final headings = <String, double>{};
  Geo? user;
  bool following = false;
  bool locating = false;
  double zoom = 1;
  Geo point(Vehicle v) =>
      between(starts[v.id] ?? coords(v), coords(v), motion.value);
  @override
  void didUpdateWidget(City old) {
    super.didUpdateWidget(old);
    if (old.selected != widget.selected) following = widget.selected != null;
    if (identical(old.vehicles, widget.vehicles)) return;
    final previous = {for (final v in old.vehicles) v.id: v};
    final next = <String, Geo>{};
    for (final v in widget.vehicles) {
      final a = previous[v.id];
      if (a == null || !canAnimate(a, v)) continue;
      final start = point(a);
      final delta = project(coords(v)) - project(start);
      if (delta.distance > 0.000001) {
        next[v.id] = start;
        headings[v.id] = delta.direction + math.pi / 2;
      }
    }
    starts
      ..clear()
      ..addAll(next);
    headings.removeWhere((id, _) => !previous.containsKey(id));
    motion.duration = Duration(milliseconds: widget.path.isEmpty ? 1600 : 1000);
    if (next.isNotEmpty && !MediaQuery.disableAnimationsOf(context))
      motion.forward(from: 0);
    else
      motion.value = 1;
  }

  @override
  void dispose() {
    motion.dispose();
    super.dispose();
  }

  Future<void> gps() async {
    if (user != null) {
      setState(() => user = null);
      return;
    }
    setState(() => locating = true);
    try {
      final here = await locate();
      if (mounted) setState(() => user = here);
    } catch (_) {
      if (mounted)
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('Não foi possível obter a sua localização.'),
          ),
        );
    } finally {
      if (mounted) setState(() => locating = false);
    }
  }

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, b) {
      final visible = widget.vehicles.where(City.covers).toList();
      final active =
          visible.where((v) => v.id == widget.selected).firstOrNull ??
          visible.firstOrNull;
      final stop = active?.next?.stop;
      final target = stop == null ? null : (stop.lat, stop.lon);
      final wide = b.maxWidth > 680;
      final compact = b.maxHeight < 280;
      final top = wide || compact ? 0.0 : 92.0;
      final scale =
          math.max(
            math.min(b.maxWidth * 1.58, (b.maxHeight - top) * 1.62),
            math.max(b.maxWidth, b.maxHeight) * .64,
          ) *
          zoom;
      final size = Offset(b.maxWidth, b.maxHeight);
      final iconColor = Theme.of(context).colorScheme.onSurface;
      final bg = Theme.of(context).colorScheme.surface;
      return ClipRect(
        child: Stack(
          fit: StackFit.expand,
          children: [
            AnimatedBuilder(
              animation: motion,
              builder: (context, child) {
                final origin = following && active != null
                    ? project(point(active))
                    : project((38.7135, -9.141));
                final center = size / 2 + Offset(0, top / 2) - origin * scale;
                Offset at(Geo p) => center + project(p) * scale;
                return Stack(
                  children: [
                    Positioned(
                      left: center.dx - scale,
                      top: center.dy - scale,
                      width: scale * 2,
                      height: scale * 2,
                      child: child!,
                    ),
                    if (widget.path.isNotEmpty)
                      Positioned.fill(
                        child: CustomPaint(
                          painter: Track(
                            widget.path.map(at).toList(),
                            widget.color,
                          ),
                        ),
                      ),
                    if (target != null)
                      Positioned(
                        left: at(target).dx - 12,
                        top: at(target).dy - 12,
                        child: const Icon(
                          Icons.location_on,
                          size: 24,
                          color: Color(0xffe04425),
                        ),
                      ),
                    if (user != null)
                      Positioned(
                        left: at(user!).dx - 10,
                        top: at(user!).dy - 10,
                        child: Container(
                          width: 20,
                          height: 20,
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            color: Colors.blue,
                            border: Border.all(width: 3, color: Colors.white),
                          ),
                        ),
                      ),
                    for (final v in [
                      ...visible.where((v) => v != active),
                      if (active != null) active,
                    ])
                      Positioned(
                        left: at(point(v)).dx - 33,
                        top: at(point(v)).dy - 33,
                        child: Semantics(
                          button: true,
                          label: 'Seguir ${v.id}',
                          child: GestureDetector(
                            behavior: HitTestBehavior.opaque,
                            onTap: () {
                              setState(() => following = true);
                              widget.onPick(v);
                            },
                            child: CustomPaint(
                              size: const Size.square(66),
                              painter: VehiclePaint(
                                widget.color,
                                headings[v.id] ?? 0,
                                v == active,
                                v.mode,
                              ),
                            ),
                          ),
                        ),
                      ),
                  ],
                );
              },
              child: Image.asset('assets/lisboa.webp', fit: BoxFit.fill),
            ),
            if (active != null && !compact)
              Positioned(
                top: 12,
                left: 12,
                width: math.min(b.maxWidth - 78, 340),
                child: Info(
                  active,
                  widget.label,
                  user,
                  widget.color,
                  widget.path.isNotEmpty,
                ),
              ),
            if (active != null)
              Positioned(
                right: 12,
                top: 12,
                child: Material(
                  elevation: 3,
                  color: bg,
                  borderRadius: BorderRadius.circular(18),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      IconButton(
                        tooltip: following
                            ? 'Ver toda a zona'
                            : 'Seguir veículo',
                        onPressed: () => setState(() {
                          following = !following;
                          if (!following) zoom = 1;
                        }),
                        icon: Icon(
                          following
                              ? Icons.zoom_out_map
                              : Icons.center_focus_strong,
                          color: following ? widget.color : iconColor,
                        ),
                      ),
                      IconButton(
                        tooltip: user == null
                            ? 'Distância até mim'
                            : 'Ocultar localização',
                        onPressed: locating ? null : gps,
                        icon: Icon(
                          Icons.my_location,
                          color: user == null ? iconColor : Colors.blue,
                        ),
                      ),
                      if (!compact) ...[
                        IconButton(
                          tooltip: 'Aproximar',
                          icon: const Icon(Icons.add),
                          onPressed: zoom >= 3
                              ? null
                              : () => setState(() {
                                  zoom += .5;
                                  following = true;
                                }),
                        ),
                        IconButton(
                          tooltip: 'Afastar',
                          icon: const Icon(Icons.remove),
                          onPressed: zoom <= 1
                              ? null
                              : () => setState(() => zoom -= .5),
                        ),
                      ],
                    ],
                  ),
                ),
              ),
            Positioned(
              left: 6,
              bottom: 23,
              child: InkWell(
                onTap: widget.attribution,
                child: const ColoredBox(
                  color: Color(0xdfffffff),
                  child: Padding(
                    padding: EdgeInsets.all(3),
                    child: Text(
                      '© OpenStreetMap · OpenFreeMap · OpenMapTiles',
                      style: TextStyle(fontSize: 10, color: Colors.black87),
                    ),
                  ),
                ),
              ),
            ),
          ],
        ),
      );
    },
  );
}

class Info extends StatelessWidget {
  final Vehicle v;
  final String label;
  final Geo? user;
  final Color color;
  final bool demo;
  const Info(this.v, this.label, this.user, this.color, this.demo, {super.key});
  @override
  Widget build(BuildContext context) {
    final next = v.next;
    final stop = next?.stop;
    final target = user ?? (stop == null ? null : (stop.lat, stop.lon));
    final arrival = next?.arrival;
    final remaining = arrival?.difference(DateTime.now()).inSeconds;
    final eta = remaining == null || remaining < 0
        ? '—'
        : remaining < 60
        ? '${remaining}s'
        : '${(remaining / 60).ceil()} min';
    final title = stop?.name ?? 'Sem paragem indicada';
    final distance = target == null
        ? 'Usar GPS'
        : distanceText(metres(coords(v), target));
    return Material(
      elevation: 6,
      shadowColor: Colors.black38,
      color: const Color(0xff171934),
      borderRadius: BorderRadius.circular(19),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
        child: DefaultTextStyle(
          style: const TextStyle(
            fontFamily: 'Manrope',
            color: Colors.white,
            fontSize: 12,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 8,
                      vertical: 3,
                    ),
                    decoration: BoxDecoration(
                      color: color,
                      borderRadius: BorderRadius.circular(7),
                    ),
                    child: ConstrainedBox(
                      constraints: const BoxConstraints(maxWidth: 56),
                      child: Text(
                        label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(fontWeight: FontWeight.w800),
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      '${v.mode} ${v.id}',
                      overflow: TextOverflow.ellipsis,
                      maxLines: 1,
                    ),
                  ),
                  Text(
                    demo
                        ? 'Demo'
                        : v.observed.toLocal().toString().substring(11, 19),
                    style: const TextStyle(color: Color(0xff8ff8d8)),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              Text(
                title,
                style: const TextStyle(
                  fontWeight: FontWeight.w800,
                  fontSize: 17,
                ),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              const SizedBox(height: 5),
              Row(
                children: [
                  Expanded(
                    child: Text(
                      '$distance ${user != null
                          ? "até si"
                          : target != null
                          ? "em linha reta"
                          : ""}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  Text(
                    arrival == null
                        ? 'Sem previsão'
                        : '${demo
                              ? "Sim."
                              : next!.live
                              ? "Prev."
                              : "Horário"} · $eta',
                    style: const TextStyle(
                      fontWeight: FontWeight.w800,
                      color: Color(0xff8ff8d8),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class VehiclePaint extends CustomPainter {
  final Color color;
  final double angle;
  final bool active;
  final String mode;
  VehiclePaint(this.color, this.angle, this.active, this.mode);
  @override
  void paint(Canvas canvas, Size size) {
    canvas.translate(33, 33);
    final paint = Paint();
    if (active) {
      canvas.drawCircle(
        Offset.zero,
        31,
        paint..color = color.withValues(alpha: .21),
      );
      canvas.drawCircle(
        Offset.zero,
        25,
        paint..color = color.withValues(alpha: .19),
      );
    }
    canvas.rotate(angle);
    canvas.scale(active ? 1.12 : .9);
    void box(
      double x,
      double y,
      double w,
      double h,
      double radius,
      Color shade,
    ) {
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(x, y, w, h),
          Radius.circular(radius),
        ),
        paint..color = shade,
      );
    }

    const navy = Color(0xff131c39);
    final taxi = mode == 'Táxi';
    canvas.drawShadow(
      Path()..addRRect(
        RRect.fromRectAndRadius(
          const Rect.fromLTWH(-12, -21, 24, 42),
          const Radius.circular(7),
        ),
      ),
      Colors.black,
      6,
      false,
    );
    box(-12, -21, 24, 42, 7, Colors.white);
    box(-10, -19, 20, 38, 5, color);
    box(-8, -16, 16, 8, 3, navy);
    box(-8, 12, 16, 5, 2, navy);
    for (final x in [-10.0, 7.0]) {
      box(x, -7, 3, 17, 1, navy);
      box(x, -18, 3, 3, 1, Colors.white);
      box(x, 15, 3, 3, 1, Colors.redAccent);
    }
    box(-5, -5, 10, 14, 2, Colors.white);
    box(-3, -3, 6, taxi ? 3 : 7, 1, const Color(0xffbbc4db));
    canvas.drawPath(
      Path()
        ..moveTo(0, -29)
        ..lineTo(-6, -23)
        ..lineTo(6, -23)
        ..close(),
      paint..color = navy,
    );
  }

  @override
  bool shouldRepaint(VehiclePaint old) =>
      old.angle != angle ||
      old.active != active ||
      old.color != color ||
      old.mode != mode;
}

class Track extends CustomPainter {
  final List<Offset> points;
  final Color color;
  Track(this.points, this.color);
  @override
  void paint(Canvas canvas, Size size) {
    final path = Path()..addPolygon(points, false);
    for (final w in [9.0, 5.0]) {
      canvas.drawPath(
        path,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeJoin = StrokeJoin.round
          ..strokeCap = StrokeCap.round
          ..strokeWidth = w
          ..color = w == 9 ? Colors.white : color,
      );
    }
    for (int i = 0; i < points.length; i += 3) {
      canvas.drawCircle(points[i], 5, Paint()..color = color);
      canvas.drawCircle(points[i], 2.7, Paint()..color = Colors.white);
    }
  }

  @override
  bool shouldRepaint(Track old) => true;
}
