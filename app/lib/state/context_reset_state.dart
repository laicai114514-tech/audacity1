import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// How many finished replies this device lets a conversation keep before it
/// compacts the context by itself.
///
/// It is a phone-side habit, not a channel or model field: the Host reads model
/// entries strictly, so an unknown key there would fail the route's config
/// validation and take every custom channel down with it. The number therefore
/// lives in this device's preferences and is applied by [ChatController], which
/// runs `/compact` once the count is reached.
///
/// Zero means never.
class ContextResetController extends Notifier<int> {
  static const prefsKey = 'chat_context_reset_every';

  /// Ten replies: long enough to keep a thread coherent, short enough that the
  /// context does not quietly fill up on a phone.
  static const defaultEvery = 10;

  late Future<void> _loaded;

  @override
  int build() {
    _loaded = _load();
    return defaultEvery;
  }

  Future<void> get ready => _loaded;

  Future<void> _load() async {
    try {
      final stored = (await SharedPreferences.getInstance()).getInt(prefsKey);
      if (stored != null && ref.mounted) state = stored;
    } catch (_) {}
  }

  Future<void> set(int every) async {
    await _loaded;
    if (!ref.mounted) return;
    state = every;
    try {
      await (await SharedPreferences.getInstance()).setInt(prefsKey, every);
    } catch (_) {}
  }
}

final contextResetProvider = NotifierProvider<ContextResetController, int>(ContextResetController.new);
