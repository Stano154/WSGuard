import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'app_settings.dart';
import 'blocked_list.dart';
import 'blocker_api.dart';
import 'l10n.dart';
import 'lock_screen.dart';
import 'rule_card.dart';
import 'timer_picker.dart';

class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key});

  static const appVersion = '1.0.0';

  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> with WidgetsBindingObserver {
  static const _lengths = [5, 10, 15, 30, 60];
  static const _perDay = [0, 1, 2, 3, 5, 10];

  BlockerState _state = const BlockerState();
  bool _busy = false;
  Timer? _poll;

  S get s => S.of(context);

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
    // Odpočet časového blokovania filtra sa mení, preto stav obnovujeme.
    _poll = Timer.periodic(const Duration(seconds: 3), (_) => _refresh());
  }

  @override
  void dispose() {
    _poll?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _refresh();
  }

  Future<void> _refresh() async {
    final st = await BlockerApi.getState();
    if (mounted) setState(() => _state = st);
  }

  void _toast(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(text)));
  }

  // ---------- dočasné odblokovanie ----------

  Future<void> _setUnblock(String key, int value) async {
    final ok = await BlockerApi.setSetting(key, '$value');
    if (!ok) _toast(s.lockedToast);
    await _refresh();
  }

  // ---------- heslo ----------

  Future<void> _setPassword() async {
    final password = await showPasswordDialog(context, title: s.setPassword, create: true);
    if (password == null) return;
    await appSettings.setPassword(password);
    _toast(s.passwordSet);
  }

  Future<void> _removePassword() async {
    if (_state.uninstallProtection) return _toast(s.turnOffProtectionFirst);
    final ok = await showPasswordDialog(context, title: s.removePasswordTitle, create: false);
    if (ok == null) return;
    await appSettings.clearPassword();
    _toast(s.passwordRemoved);
  }

  Future<void> _changePassword() async {
    final current = await showPasswordDialog(context, title: s.changePassword, create: false);
    if (current == null || !mounted) return;
    final password = await showPasswordDialog(context, title: s.newPassword, create: true);
    if (password == null) return;
    await appSettings.setPassword(password);
    _toast(s.passwordChanged);
  }

  // ---------- ochrana proti odinštalovaniu ----------

  Future<void> _setUninstallProtection(bool on) async {
    if (_busy) return;
    if (on && !appSettings.hasPassword) {
      _toast(s.needsPassword);
      return _setPassword();
    }
    if (!on) {
      if (_state.isLocked) return _toast(s.lockedToast);
      final ok = await showPasswordDialog(context, title: s.uninstallProtection, create: false);
      if (ok == null) return;
    }
    setState(() => _busy = true);
    try {
      final result = await BlockerApi.setUninstallProtection(on);
      if (on) {
        _toast(result ? s.protectionOnToast : s.protectionNotActivated);
      } else {
        _toast(s.protectionOffToast);
      }
    } on PlatformException catch (e) {
      if (e.code == 'locked') _toast(s.lockedToast);
    } finally {
      await _refresh();
      if (mounted) setState(() => _busy = false);
    }
  }

  // ---------- obsah pre dospelých ----------

  Future<void> _setAdultFilter(bool on) async {
    if (_busy) return;
    if (!on) {
      // Vypnúť sa dá iba mimo časového blokovania a (ak je nastavené) iba s heslom.
      if (_state.isLocked) return _toast(s.lockedToast);
      if (appSettings.hasPassword) {
        final ok = await showPasswordDialog(context, title: s.adultTitle, create: false);
        if (ok == null) return;
      }
    }
    setState(() => _busy = true);
    try {
      final ok = await BlockerApi.setSetting('adultFilter', on ? '1' : null);
      _toast(!ok ? s.lockedToast : (on ? s.adultOnToast : s.adultOffToast));
    } finally {
      await _refresh();
      if (mounted) setState(() => _busy = false);
    }
  }

  /// "Zablokovať na čas" pre filter – bežiace blokovanie sa dá iba predĺžiť.
  Future<void> _timeAdultFilter() async {
    final until = await showBlockForTimeSheet(
      context,
      name: s.adultSection,
      currentEnd: _state.timerEnd(adultKey),
    );
    if (until == null || !mounted) return;
    final ok = await confirmTimedBlock(
      context,
      end: until,
      minutes: _state.unblockMinutes,
      perDay: _state.unblockPerDay,
    );
    if (!ok) return;
    final st = await BlockerApi.setTimer(adultKey, until);
    if (mounted) setState(() => _state = st);
    _toast(st.isProtected
        ? s.adultTimedToast(until)
        : '${s.adultTimedToast(until)}. ${s.adultNeedsProtection}');
  }

  Future<void> _cancelAdultTimer() async {
    if (!await confirmCancelTimer(context, s.adultSection)) return;
    final r = await BlockerApi.cancelTimer(adultKey);
    if (mounted) setState(() => _state = r.state);
    _toast(r.ok ? s.timerCancelled(s.adultShort) : s.cancelTooLate);
  }

  Future<void> _unblockAdultFilter() async {
    final r = await BlockerApi.pause(adultKey);
    if (mounted) setState(() => _state = r.state);
    _toast(r.ok ? s.adultUnblockedToast(_state.unblockMinutes) : s.unblockLimit);
  }

  void _showAdultInfo() {
    showDialog<void>(
      context: context,
      builder: (context) {
        final s = S.of(context);
        final theme = Theme.of(context);
        Widget section(String title, String body) => Padding(
              padding: const EdgeInsets.only(bottom: 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: theme.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
                  const SizedBox(height: 6),
                  Text(body),
                ],
              ),
            );
        return AlertDialog(
          icon: const Icon(Icons.info_outline_rounded),
          title: Text(s.adultInfoTitle),
          content: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                section(s.adultInfoHowTitle, s.adultInfoHow),
                section(s.adultInfoWhereTitle, s.adultInfoWhere),
                section(s.adultInfoLimitsTitle, s.adultInfoLimits),
              ],
            ),
          ),
          actions: [
            FilledButton(onPressed: () => Navigator.pop(context), child: Text(s.close)),
          ],
        );
      },
    );
  }

  void _showAutoRestoreGuide() {
    showDialog<void>(
      context: context,
      builder: (context) {
        final s = S.of(context);
        final scheme = Theme.of(context).colorScheme;
        return AlertDialog(
          icon: const Icon(Icons.restart_alt_rounded),
          title: Text(s.autoRestoreTitle),
          content: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(s.autoRestoreWhy),
                const SizedBox(height: 12),
                Text(s.autoRestoreSteps),
                const SizedBox(height: 8),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: scheme.surfaceContainerHighest,
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: const SelectableText(
                    'adb shell pm grant sk.webostudio.web_blocker android.permission.WRITE_SECURE_SETTINGS',
                    style: TextStyle(fontFamily: 'monospace', fontSize: 12),
                  ),
                ),
                const SizedBox(height: 12),
                Text(s.autoRestoreNote,
                    style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13)),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Clipboard.setData(const ClipboardData(
                  text: 'adb shell pm grant sk.webostudio.web_blocker '
                      'android.permission.WRITE_SECURE_SETTINGS')),
              child: Text(s.copyCommand),
            ),
            FilledButton(onPressed: () => Navigator.pop(context), child: Text(s.close)),
          ],
        );
      },
    );
  }

  void _showUninstallGuide() {
    showDialog<void>(
      context: context,
      builder: (context) {
        final s = S.of(context);
        final theme = Theme.of(context);
        Widget section(String title, String body, {bool mono = false}) => Padding(
              padding: const EdgeInsets.only(bottom: 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: theme.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
                  const SizedBox(height: 6),
                  SelectableText(
                    body,
                    style: mono ? const TextStyle(fontFamily: 'monospace', fontSize: 12) : null,
                  ),
                ],
              ),
            );
        return AlertDialog(
          icon: const Icon(Icons.info_outline_rounded),
          title: Text(s.uninstallGuideTitle),
          content: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                section(s.uninstallGuideNormalTitle, s.uninstallGuideNormal),
                section(s.uninstallGuideForgotTitle, s.uninstallGuideForgot),
                section(s.uninstallGuidePcTitle, s.uninstallGuidePc, mono: true),
              ],
            ),
          ),
          actions: [
            FilledButton(onPressed: () => Navigator.pop(context), child: Text(s.close)),
          ],
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final locked = _state.isLocked;
    final adultStatus = _state.adultStatus;
    final adultTimed = adultStatus.isTimedLock;

    return ListenableBuilder(
      listenable: appSettings,
      builder: (context, _) => Scaffold(
        appBar: AppBar(title: Text(s.settings)),
        body: ListView(
          padding: EdgeInsets.fromLTRB(16, 8, 16, MediaQuery.viewPaddingOf(context).bottom + 32),
          children: [
            _Section(title: s.appearance, children: [
              _Label(icon: Icons.palette_outlined, text: s.theme),
              SegmentedButton<ThemeMode>(
                segments: [
                  ButtonSegment(
                      value: ThemeMode.light,
                      icon: const Icon(Icons.light_mode_rounded),
                      label: Text(s.themeLight)),
                  ButtonSegment(
                      value: ThemeMode.system,
                      icon: const Icon(Icons.brightness_auto_rounded),
                      label: Text(s.themeSystem)),
                  ButtonSegment(
                      value: ThemeMode.dark,
                      icon: const Icon(Icons.dark_mode_rounded),
                      label: Text(s.themeDark)),
                ],
                selected: {appSettings.themeMode},
                showSelectedIcon: false,
                onSelectionChanged: (v) => appSettings.setThemeMode(v.first),
              ),
              const SizedBox(height: 20),
              _Label(icon: Icons.translate_rounded, text: s.language),
              SegmentedButton<String>(
                segments: const [
                  ButtonSegment(value: 'sk', label: Text('🇸🇰  Slovenčina')),
                  ButtonSegment(value: 'en', label: Text('🇬🇧  English')),
                ],
                selected: {appSettings.language},
                showSelectedIcon: false,
                onSelectionChanged: (v) => appSettings.setLanguage(v.first),
              ),
            ]),
            const SizedBox(height: 16),
            _Section(title: s.adultSection, children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: Icon(Icons.eighteen_up_rating_rounded, color: scheme.onSurfaceVariant),
                  ),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Flexible(
                              child: Text(s.adultTitle,
                                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16)),
                            ),
                            IconButton(
                              tooltip: s.adultInfoTitle,
                              visualDensity: VisualDensity.compact,
                              icon: Icon(Icons.info_outline_rounded, size: 20, color: scheme.primary),
                              onPressed: _showAdultInfo,
                            ),
                          ],
                        ),
                        Text(s.adultHint,
                            style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13)),
                        if (_state.adultFilter && !_state.isProtected) ...[
                          const SizedBox(height: 8),
                          Text(s.adultNeedsProtection,
                              style: TextStyle(color: scheme.tertiary, fontSize: 13)),
                        ],
                        const SizedBox(height: 10),
                        RuleStatusInfo(
                          status: adultStatus,
                          methodActive: _state.isProtected,
                          timerEnd: _state.timerEnd(adultKey),
                          pauseEnd: _state.pauseEnd(adultKey),
                          cancelEnd: _state.cancelEnd(adultKey),
                          onCancelTimer: _cancelAdultTimer,
                          unblocksLeft:
                              _state.unblockAllowed ? _state.unblocksLeft(adultKey) : null,
                          unblockMinutes: _state.unblockMinutes,
                          onUnblock: _unblockAdultFilter,
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  if (locked && _state.adultFilter)
                    Padding(
                      padding: const EdgeInsets.only(top: 16, right: 4),
                      child: Icon(Icons.lock_clock_rounded, color: scheme.primary),
                    ),
                  // Počas vlastného časového blokovania vypínač nemá zmysel – ukáže sa iba zámok.
                  if (!adultTimed)
                    Padding(
                      padding: const EdgeInsets.only(top: 6),
                      child: Switch(
                        value: _state.adultFilter,
                        onChanged: _busy || (locked && _state.adultFilter) ? null : _setAdultFilter,
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 14),
              FilledButton.tonalIcon(
                onPressed: _busy ? null : _timeAdultFilter,
                icon: const Icon(Icons.lock_clock_rounded),
                label: Text(adultTimed ? s.extendBlock : s.blockForTime),
              ),
            ]),
            const SizedBox(height: 16),
            _Section(title: s.tempUnblock, children: [
              Text(s.tempUnblockHint,
                  style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13)),
              if (locked) ...[
                const SizedBox(height: 10),
                Notice(text: s.lockedBanner(_state.lockedUntil!), icon: Icons.lock_clock_rounded),
              ],
              const SizedBox(height: 16),
              _Label(icon: Icons.timer_outlined, text: s.unblockLength),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final m in _lengths)
                    ChoiceChip(
                      label: Text('$m min'),
                      selected: _state.unblockMinutes == m,
                      showCheckmark: false,
                      onSelected: locked ? null : (_) => _setUnblock('unblockMinutes', m),
                    ),
                ],
              ),
              const SizedBox(height: 16),
              _Label(icon: Icons.repeat_rounded, text: s.unblockPerDayLabel),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final n in _perDay)
                    ChoiceChip(
                      label: Text(n == 0 ? s.never : '$n×'),
                      selected: _state.unblockPerDay == n,
                      showCheckmark: false,
                      onSelected: locked ? null : (_) => _setUnblock('unblockPerDay', n),
                    ),
                ],
              ),
            ]),
            const SizedBox(height: 16),
            _Section(title: s.security, children: [
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                secondary: const Icon(Icons.lock_rounded),
                title: Text(s.lockApp, style: const TextStyle(fontWeight: FontWeight.w600)),
                subtitle: Text(s.lockAppHint),
                value: appSettings.hasPassword,
                onChanged: (on) => on ? _setPassword() : _removePassword(),
              ),
              if (appSettings.hasPassword)
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  leading: const Icon(Icons.password_rounded),
                  title: Text(s.changePassword),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: _changePassword,
                ),
              const Divider(height: 24),
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: Icon(Icons.shield_rounded, color: scheme.onSurfaceVariant),
                  ),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Flexible(
                              child: Text(s.uninstallProtection,
                                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16)),
                            ),
                            IconButton(
                              tooltip: s.uninstallGuideTitle,
                              visualDensity: VisualDensity.compact,
                              icon: Icon(Icons.info_outline_rounded, size: 20, color: scheme.primary),
                              onPressed: _showUninstallGuide,
                            ),
                          ],
                        ),
                        Text(s.uninstallProtectionHint,
                            style: TextStyle(color: scheme.onSurfaceVariant, fontSize: 13)),
                        if (_state.uninstallProtection && !_state.accessibilityActive) ...[
                          const SizedBox(height: 8),
                          Text(s.needsA11y,
                              style: TextStyle(color: scheme.tertiary, fontSize: 13)),
                        ],
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  Padding(
                    padding: const EdgeInsets.only(top: 6),
                    child: Switch(
                      value: _state.uninstallProtection,
                      onChanged: _busy ? null : _setUninstallProtection,
                    ),
                  ),
                ],
              ),
              const Divider(height: 24),
              // Poistka: okamžité znova zapnutie služby prístupnosti (povolenie z počítača).
              ListTile(
                contentPadding: EdgeInsets.zero,
                leading: Icon(
                  _state.a11yAutoRestore ? Icons.verified_user_rounded : Icons.restart_alt_rounded,
                  color: _state.a11yAutoRestore ? scheme.primary : scheme.onSurfaceVariant,
                ),
                title: Text(s.autoRestoreTitle, style: const TextStyle(fontWeight: FontWeight.w600)),
                subtitle: Text(_state.a11yAutoRestore ? s.autoRestoreOn : s.autoRestoreOff),
                trailing: Icon(Icons.info_outline_rounded, color: scheme.primary),
                onTap: _showAutoRestoreGuide,
              ),
            ]),
            const SizedBox(height: 16),
            _Section(title: s.about, children: [
              Row(
                children: [
                  ClipRRect(
                    borderRadius: BorderRadius.circular(14),
                    child: Image.asset('assets/branding/wsguard_mark.png', width: 56, height: 56),
                  ),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text('WSGuard',
                            style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700)),
                        Text('${s.version} ${SettingsPage.appVersion}',
                            style: TextStyle(color: scheme.onSurfaceVariant)),
                      ],
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              Text(s.aboutBody, style: TextStyle(color: scheme.onSurfaceVariant)),
            ]),
          ],
        ),
      ),
    );
  }
}

class _Section extends StatelessWidget {
  const _Section({required this.title, required this.children});

  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 16),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        borderRadius: BorderRadius.circular(20),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(title,
              style: TextStyle(
                  color: scheme.primary, fontWeight: FontWeight.w700, letterSpacing: 0.2)),
          const SizedBox(height: 12),
          ...children,
        ],
      ),
    );
  }
}

class _Label extends StatelessWidget {
  const _Label({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        children: [
          Icon(icon, size: 20, color: Theme.of(context).colorScheme.onSurfaceVariant),
          const SizedBox(width: 8),
          Expanded(child: Text(text, style: const TextStyle(fontWeight: FontWeight.w600))),
        ],
      ),
    );
  }
}
