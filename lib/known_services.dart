import 'package:flutter/material.dart';

/// Známe služby – pekný názov, farba a balíky ich aplikácií.
class KnownService {
  const KnownService(this.name, this.domain, this.color, {this.packages = const []});

  final String name;
  final String domain;
  final Color color;

  /// Aplikácie tejto služby – pri rýchlom výbere sa zablokujú tiež (ak sú nainštalované).
  final List<String> packages;

  Color get onColor =>
      ThemeData.estimateBrightnessForColor(color) == Brightness.dark ? Colors.white : Colors.black;
}

const knownServices = [
  KnownService('Instagram', 'instagram.com', Color(0xFFE1306C),
      packages: ['com.instagram.android', 'com.instagram.lite']),
  KnownService('Facebook', 'facebook.com', Color(0xFF1877F2),
      packages: ['com.facebook.katana', 'com.facebook.lite']),
  KnownService('TikTok', 'tiktok.com', Color(0xFF111111),
      packages: ['com.zhiliaoapp.musically', 'com.ss.android.ugc.trill', 'com.zhiliaoapp.musically.go']),
  KnownService('YouTube', 'youtube.com', Color(0xFFFF0000),
      packages: ['com.google.android.youtube']),
  KnownService('YouTube Shorts', 'youtube.com/shorts', Color(0xFFFF0000)),
  KnownService('X / Twitter', 'x.com', Color(0xFF14171A), packages: ['com.twitter.android']),
  KnownService('Reddit', 'reddit.com', Color(0xFFFF4500), packages: ['com.reddit.frontpage']),
  KnownService('Netflix', 'netflix.com', Color(0xFFE50914), packages: ['com.netflix.mediaclient']),
  KnownService('Twitch', 'twitch.tv', Color(0xFF9146FF), packages: ['tv.twitch.android.app']),
  KnownService('Snapchat', 'snapchat.com', Color(0xFFFFFC00), packages: ['com.snapchat.android']),
  KnownService('Pinterest', 'pinterest.com', Color(0xFFE60023), packages: ['com.pinterest']),
];

/// Časť aplikácie, ktorá sa dá blokovať samostatne (zvyšok aplikácie funguje).
/// V zozname aplikácií má id "balík#časť" – musí sedieť s AppSections.kt.
class AppSection {
  const AppSection(this.id, this.app, this.part, this.color, this.web);

  final String id;

  /// Názov aplikácie ("Instagram") a časti ("Reels").
  final String app;
  final String part;
  final Color color;

  /// Webová podoba, ktorá sa blokuje spolu s ňou.
  final String web;

  String get name => '$app $part';
  String get package => id.substring(0, id.indexOf('#'));

  Color get onColor =>
      ThemeData.estimateBrightnessForColor(color) == Brightness.dark ? Colors.white : Colors.black;
}

const appSections = [
  AppSection('com.instagram.android#reels', 'Instagram', 'Reels', Color(0xFFE1306C),
      'instagram.com/reels'),
  AppSection('com.google.android.youtube#shorts', 'YouTube', 'Shorts', Color(0xFFFF0000),
      'youtube.com/shorts'),
  AppSection('com.facebook.katana#reels', 'Facebook', 'Reels', Color(0xFF1877F2),
      'facebook.com/reel'),
  AppSection('com.snapchat.android#spotlight', 'Snapchat', 'Spotlight', Color(0xFFFFFC00),
      'snapchat.com/spotlight'),
];

bool isAppSection(String id) => id.contains('#');

AppSection? sectionFor(String id) {
  for (final s in appSections) {
    if (s.id == id) return s;
  }
  return null;
}

/// Balík aplikácie – pri časti aplikácie balík pred "#".
String basePackage(String id) => isAppSection(id) ? id.substring(0, id.indexOf('#')) : id;

KnownService? serviceForDomain(String entry) {
  for (final s in knownServices) {
    if (s.domain == entry) return s;
  }
  return null;
}
