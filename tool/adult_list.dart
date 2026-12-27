// Pripraví vstavaný zoznam stránok pre dospelých pre filter v aplikácii.
//
// Zdroj: StevenBlack/hosts – alternates/porn-only (licencia MIT)
//   https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts
//
// Použitie (z koreňa projektu):
//   dart run tool/adult_list.dart <stiahnutý hosts súbor>
//
// Výsledok: android/app/src/main/assets/adult_domains.txt – jedna doména na riadok
// (obyčajný text – APK ho skomprimuje samo; súbory .gz by Android pri balení premenoval).
// Subdomény, ktoré pokrýva už nadradená doména, sa vynechajú (filter blokuje aj subdomény).
import 'dart:convert';
import 'dart:io';

/// Domény, ktoré zdrojový zoznam blokuje zbytočne (bežné stránky, nie obsah pre dospelých).
const _exceptions = {
  'hyperinzerce.cz', // inzertný portál – blokuje sa iba erotika.hyperinzerce.cz
  'odkazy.seznam.cz',
  'box.sk',
  'astalavista.box.sk',
};

void main(List<String> args) {
  if (args.length != 1) {
    stderr.writeln('Použitie: dart run tool/adult_list.dart <hosts súbor>');
    exit(64);
  }
  final valid = RegExp(r'^[a-z0-9_-]+(\.[a-z0-9_-]+)+$');
  final domains = <String>{};
  for (final raw in File(args[0]).readAsLinesSync()) {
    final line = raw.split('#').first.trim();
    if (line.isEmpty) continue;
    final parts = line.split(RegExp(r'\s+'));
    if (parts.length < 2 || (parts[0] != '0.0.0.0' && parts[0] != '127.0.0.1')) continue;
    var d = parts[1].toLowerCase();
    if (d.startsWith('www.')) d = d.substring(4);
    if (!valid.hasMatch(d) || _exceptions.contains(d)) continue;
    domains.add(d);
  }

  // Ak je v zozname aj nadradená doména, subdoména je zbytočná.
  bool coveredByParent(String d) {
    var s = d;
    while (true) {
      final dot = s.indexOf('.');
      if (dot < 0) return false;
      s = s.substring(dot + 1);
      if (!s.contains('.')) return false;
      if (domains.contains(s)) return true;
    }
  }

  final result = domains.where((d) => !coveredByParent(d)).toList()..sort();
  final text = StringBuffer()
    ..writeln('# WSGuard – stránky pre dospelých. Zdroj: StevenBlack/hosts porn-only (MIT).')
    ..writeln('# Vygenerované: ${DateTime.now().toUtc().toIso8601String()}, domén: ${result.length}');
  for (final d in result) {
    text.writeln(d);
  }

  final out = File('android/app/src/main/assets/adult_domains.txt');
  out.parent.createSync(recursive: true);
  out.writeAsStringSync(text.toString(), encoding: utf8);
  stdout.writeln('Hotovo: ${result.length} domén, ${out.lengthSync() ~/ 1024} kB -> ${out.path}');
}
