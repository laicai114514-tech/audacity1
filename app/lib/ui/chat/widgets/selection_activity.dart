// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// See THIRD_PARTY_NOTICES.md.

import 'package:flutter/widgets.dart';

/// Whether some message below is being selected right now.
///
/// Each message carries its own [SelectionArea], so the list cannot see their
/// selections the way it would see one of its own: this is how a row says "a
/// finger is dragging over text", and the list keeps that text built and
/// scrolls under the finger.
class SelectionActivity extends InheritedNotifier<ValueNotifier<bool>> {
  const SelectionActivity({super.key, required ValueNotifier<bool> active, required super.child})
    : super(notifier: active);

  /// The notifier without subscribing to it: a row only writes, and rebuilding
  /// every message on each selection change would throw the drag away.
  static ValueNotifier<bool>? maybeOf(BuildContext context) =>
      context.getInheritedWidgetOfExactType<SelectionActivity>()?.notifier;
}
