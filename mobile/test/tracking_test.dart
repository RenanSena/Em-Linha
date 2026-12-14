import 'package:em_linha/city.dart';
import 'package:em_linha/transit.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

Vehicle sample(double lat,int seconds,{String trip='t'})=>(id:'52',trip:trip,mode:'Autocarro',lat:lat,lon:-9.14,observed:DateTime.utc(2026,1,1,10,0,seconds),next:(stop:(id:'a',name:'Rossio',lat:38.714,lon:-9.14),arrival:null,live:false));
void main(){
 test('limites de movimento e distância',(){
 final a=sample(38.715,0);
 expect(canAnimate(a,sample(38.716,20)),isTrue);
 expect(canAnimate(a,sample(38.716,20,trip:'other')),isFalse);
 expect(canAnimate(a,sample(38.716,60)),isFalse);
 expect(canAnimate(a,sample(38.78,1)),isFalse);
 expect(metres(coords(a),(38.714,-9.14)),closeTo(111,1));
 });
 testWidgets('transição entre leituras, paragem e modo seguir',(t)async{
 Widget map(Vehicle v)=>MaterialApp(home:Scaffold(body:City([v],const [],Colors.indigo,null,(_){},(){},label:'7')));
 await t.pumpWidget(map(sample(38.715,0)));
 await t.pumpAndSettle();
 final bus=find.byWidgetPredicate((w)=>w is CustomPaint && w.painter is VehiclePaint);
 final start=t.getCenter(bus).dy;
 await t.pumpWidget(map(sample(38.716,20)));
 await t.pump(const Duration(milliseconds:800));
 final middle=t.getCenter(bus).dy;
 await t.pump(const Duration(milliseconds:900));
 expect(middle,lessThan(start));expect(t.getCenter(bus).dy,lessThan(middle));
 expect(find.text('Rossio'),findsOneWidget);
 await t.tap(find.byTooltip('Seguir veículo'));await t.pump();
 expect(find.byTooltip('Ver toda a zona'),findsOneWidget);
 });
}
