import 'package:flutter/material.dart';

import 'blocker_api.dart';
import 'known_services.dart';
import 'l10n.dart';

/// Čo sa má pridať do blokovania.
class AddResult {
  const AddResult({this.sites = const [], this.apps = const []});

  final List<String> sites;
  final List<String> apps;

  bool get isEmpty => sites.isEmpty && apps.isEmpty;
}

enum AddKind { site, app }

/// Spodný panel na pridanie stránky alebo aplikácie.
class AddSheet extends StatefulWidget {
  const AddSheet({
    super.key,
    required this.existingSites,
    required this.existingApps,
    required this.installedApps,
    this.initialKind = AddKind.site,
    this.title,
  });

  final List<String> existingSites;
  final List<String> existingApps;
  final Future<List<InstalledApp>> installedApps;
  final AddKind initialKind;
  final String? title;

  @override
  State<AddSheet> createState() => _AddSheetState();
}

class _AddSheetState extends State<AddSheet> {
  final _siteController = TextEditingController();
  final _searchController = TextEditingController();
  final _services = <KnownService>{};
  final _apps = <String>{};
  late AddKind _kind = widget.initialKind;
  List<InstalledApp> _installed = const [];
  String? _error;

  @override
  void initState() {
    super.initState();
    widget.installedApps.then((apps) {
      if (mounted) setState(() => _installed = apps);
    });
  }

  @override
  void dispose() {
    _siteController.dispose();
    _searchController.dispose();
    super.dispose();
  }

  Set<String> get _installedPackages => {for (final a in _installed) a.package};

  /// Aplikácie, ktoré pribudnú vďaka rýchlemu výberu (iba nainštalované a ešte neblokované).
  Set<String> get _serviceApps => {
        for (final s in _services)
          for (final p in s.packages)
            if (_installedPackages.contains(p) && !widget.existingApps.contains(p)) p,
      };

  int get _count {
    final typed = _siteController.text.trim().isEmpty ? 0 : 1;
    return typed + _services.length + {..._apps, ..._serviceApps}.length;
  }

  void _submit() {
    final sites = <String>{for (final s in _services) s.domain};
    final text = _siteController.text.trim();
    if (text.isNotEmpty) {
      final entry = normalizeEntry(text);
      if (entry == null) {
        return _fail(S.of(context).invalidSite);
      }
      if (widget.existingSites.contains(entry)) {
        return _fail(S.of(context).alreadyListed(entry));
      }
      sites.add(entry);
    }
    final apps = {..._apps, ..._serviceApps};
    if (sites.isEmpty && apps.isEmpty) {
      setState(() => _error = _kind == AddKind.site
          ? S.of(context).pickSomething
          : null);
      if (_kind == AddKind.app) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(S.of(context).pickApp)),
        );
      }
      return;
    }
    Navigator.pop(context, AddResult(sites: sites.toList(), apps: apps.toList()));
  }

  void _fail(String message) => setState(() {
        _kind = AddKind.site;
        _error = message;
      });

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final s = S.of(context);
    final keyboard = MediaQuery.viewInsetsOf(context).bottom;
    // Pod tlačidlom necháme miesto pre navigačný panel telefónu (Späť, Domov…).
    final bottomGap = keyboard > 0 ? 12.0 : MediaQuery.viewPaddingOf(context).bottom + 16;

    return Padding(
      padding: EdgeInsets.only(bottom: keyboard),
      child: FractionallySizedBox(
        heightFactor: 0.92,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(widget.title ?? s.addTitle,
                      style: theme.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700)),
                  const SizedBox(height: 16),
                  SizedBox(
                    width: double.infinity,
                    child: SegmentedButton<AddKind>(
                      segments: [
                        ButtonSegment(
                            value: AddKind.site,
                            icon: Icon(Icons.language_rounded),
                            label: Text(s.kindSite)),
                        ButtonSegment(
                            value: AddKind.app,
                            icon: Icon(Icons.apps_rounded),
                            label: Text(s.kindApp)),
                      ],
                      selected: {_kind},
                      onSelectionChanged: (s) => setState(() {
                        _kind = s.first;
                        FocusScope.of(context).unfocus();
                      }),
                    ),
                  ),
                ],
              ),
            ),
            Expanded(child: _kind == AddKind.site ? _siteTab(theme) : _appTab(theme)),
            DecoratedBox(
              decoration: BoxDecoration(
                color: scheme.surfaceContainerLow,
                border: Border(top: BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.5))),
              ),
              child: Padding(
                padding: EdgeInsets.fromLTRB(20, 12, 20, bottomGap),
                child: SizedBox(
                  height: 52,
                  child: FilledButton.icon(
                    onPressed: _submit,
                    icon: const Icon(Icons.block_rounded),
                    label: Text(
                      _count == 0 ? s.block : '${s.block} ($_count)',
                      style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                    ),
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _siteTab(ThemeData theme) {
    final scheme = theme.colorScheme;
    final available =
        knownServices.where((s) => !widget.existingSites.contains(s.domain)).toList();

    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
      children: [
        TextField(
          controller: _siteController,
          keyboardType: TextInputType.url,
          autocorrect: false,
          textInputAction: TextInputAction.done,
          onChanged: (_) => setState(() => _error = null),
          onSubmitted: (_) => _submit(),
          decoration: InputDecoration(
            hintText: S.of(context).siteHint,
            prefixIcon: const Icon(Icons.language_rounded),
            errorText: _error,
          ),
        ),
        const SizedBox(height: 8),
        Text(
          S.of(context).siteTip,
          style: theme.textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant),
        ),
        if (available.isNotEmpty) ...[
          const SizedBox(height: 24),
          Text(S.of(context).popular,
              style: theme.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
          const SizedBox(height: 4),
          Text(
            S.of(context).popularHint,
            style: theme.textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant),
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final s in available)
                FilterChip(
                  avatar: CircleAvatar(
                    backgroundColor: s.color,
                    child: Text(s.name[0],
                        style: TextStyle(
                            color: s.onColor, fontSize: 12, fontWeight: FontWeight.w800)),
                  ),
                  label: Text(s.name),
                  selected: _services.contains(s),
                  showCheckmark: false,
                  onSelected: (on) => setState(() {
                    on ? _services.add(s) : _services.remove(s);
                    _error = null;
                  }),
                ),
            ],
          ),
        ],
      ],
    );
  }

  Widget _appTab(ThemeData theme) {
    final scheme = theme.colorScheme;
    return FutureBuilder<List<InstalledApp>>(
      future: widget.installedApps,
      builder: (context, snapshot) {
        if (!snapshot.hasData) {
          return const Center(child: CircularProgressIndicator());
        }
        final query = _searchController.text.trim().toLowerCase();
        final apps = snapshot.data!
            .where((a) => query.isEmpty || a.label.toLowerCase().contains(query))
            .toList();
        final info = {for (final a in snapshot.data!) a.package: a};
        final sections = appSections
            .where((p) => query.isEmpty || p.name.toLowerCase().contains(query))
            .toList()
          // Najprv časti nainštalovaných aplikácií.
          ..sort((a, b) => (info.containsKey(a.package) ? 0 : 1) - (info.containsKey(b.package) ? 0 : 1));

        Widget appTile({
          required String id,
          required Widget leading,
          required String title,
          String? subtitle,
        }) {
          final already = widget.existingApps.contains(id);
          final checked = already || _apps.contains(id);
          void toggle() => setState(() => _apps.contains(id) ? _apps.remove(id) : _apps.add(id));
          return ListTile(
            enabled: !already,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
            leading: leading,
            title: Text(title, style: const TextStyle(fontWeight: FontWeight.w600)),
            subtitle: already
                ? Text(S.of(context).alreadyBlocked)
                : subtitle == null
                    ? null
                    : Text(subtitle),
            trailing: Checkbox(value: checked, onChanged: already ? null : (_) => toggle()),
            onTap: already ? null : toggle,
          );
        }

        Widget header(String title, [String? hint]) => Padding(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: theme.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
                  if (hint != null) ...[
                    const SizedBox(height: 2),
                    Text(hint,
                        style: theme.textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant)),
                  ],
                ],
              ),
            );

        final s = S.of(context);
        return Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 8),
              child: TextField(
                controller: _searchController,
                onChanged: (_) => setState(() {}),
                decoration: InputDecoration(
                  hintText: S.of(context).searchApp,
                  prefixIcon: const Icon(Icons.search_rounded),
                ),
              ),
            ),
            Expanded(
              child: apps.isEmpty && sections.isEmpty
                  ? Center(
                      child: Text(s.nothingFound, style: TextStyle(color: scheme.onSurfaceVariant)))
                  : ListView(
                      padding: const EdgeInsets.fromLTRB(8, 0, 8, 12),
                      children: [
                        // Reels, Shorts… – blokuje sa iba časť, zvyšok aplikácie funguje.
                        if (sections.isNotEmpty) ...[
                          header(s.appPartsTitle, s.appPartsHint),
                          for (final p in sections)
                            appTile(
                              id: p.id,
                              leading: SectionIcon(section: p, app: info[p.package], size: 40),
                              title: p.name,
                              subtitle: info.containsKey(p.package)
                                  ? s.appPart(p.app)
                                  : s.partNotInstalled,
                            ),
                          if (apps.isNotEmpty) header(s.wholeApps),
                        ],
                        for (final app in apps)
                          appTile(
                            id: app.package,
                            leading: AppIcon(app: app, size: 40),
                            title: app.label,
                          ),
                      ],
                    ),
            ),
          ],
        );
      },
    );
  }
}

/// Názov položky v zozname aplikácií – aplikácia alebo jej časť (napr. "Instagram Reels").
String appLabel(String id, Map<String, InstalledApp> info) =>
    sectionFor(id)?.name ?? info[id]?.label ?? id;

/// Ikona položky v zozname aplikácií – pri časti aplikácie s odznakom ▶.
Widget appLeading(String id, Map<String, InstalledApp> info, {double size = 44}) {
  final section = sectionFor(id);
  if (section != null) return SectionIcon(section: section, app: info[section.package], size: size);
  return AppIcon(app: info[id], size: size);
}

/// Ikona časti aplikácie (Reels, Shorts…): ikona aplikácie a v rohu odznak ▶.
class SectionIcon extends StatelessWidget {
  const SectionIcon({super.key, required this.section, this.app, this.size = 44});

  final AppSection section;
  final InstalledApp? app;
  final double size;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final icon = app?.icon;
    final badge = size * 0.44;
    return SizedBox(
      width: size,
      height: size,
      child: Stack(
        children: [
          if (icon != null)
            Image.memory(icon, width: size, height: size, gaplessPlayback: true)
          else
            Container(
              width: size,
              height: size,
              decoration: BoxDecoration(
                color: section.color,
                borderRadius: BorderRadius.circular(size / 3.5),
              ),
              alignment: Alignment.center,
              child: Text(section.app[0],
                  style: TextStyle(
                      color: section.onColor, fontSize: size * 0.46, fontWeight: FontWeight.w800)),
            ),
          Positioned(
            right: 0,
            bottom: 0,
            child: Container(
              width: badge,
              height: badge,
              decoration: BoxDecoration(
                color: scheme.primary,
                shape: BoxShape.circle,
                border: Border.all(color: scheme.surface, width: 1.5),
              ),
              child: Icon(Icons.play_arrow_rounded, size: badge * 0.72, color: scheme.onPrimary),
            ),
          ),
        ],
      ),
    );
  }
}

/// Ikona aplikácie (alebo náhradná, ak ju nepoznáme).
class AppIcon extends StatelessWidget {
  const AppIcon({super.key, required this.app, this.size = 44});

  final InstalledApp? app;
  final double size;

  @override
  Widget build(BuildContext context) {
    final icon = app?.icon;
    if (icon != null) {
      return Image.memory(icon, width: size, height: size, gaplessPlayback: true);
    }
    final scheme = Theme.of(context).colorScheme;
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: scheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(size / 3.5),
      ),
      child: Icon(Icons.android_rounded, color: scheme.onSurfaceVariant, size: size * 0.55),
    );
  }
}
