// Selecting text in a long reply: dragging the handle past the list's edge
// scrolls the list under the finger, and the selection survives it.

import 'package:dsh_app/state/chat_state.dart';
import 'package:dsh_app/ui/chat/chat_list.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';
import 'support/sample_chat.dart';

Finder _paragraph() => find.byWidgetPredicate(
  (w) => w is RichText && w.text.toPlainText().contains('末尾这一段是可以选中的文字'),
);

ScrollPosition _listPosition(WidgetTester tester) =>
    tester.widget<CustomScrollView>(find.byType(CustomScrollView)).controller!.position;

String _selected(RenderParagraph paragraph) => paragraph.selections
    .where((selection) => !selection.isCollapsed)
    .map((selection) => selection.textInside(paragraph.text.toPlainText()))
    .join();

Future<void> _pumpChat(WidgetTester tester) async {
  usePhoneView(tester);
  final harness = ChatHarness(
    session: 's1',
    states: {
      's1': ChatState(
        loading: false,
        items: [
          for (var i = 1; i <= 12; i++) assistant(i, List.filled(4, '第 $i 段：这段文字足够长，好让列表可以滚动。').join('\n\n')),
          assistant(13, '末尾这一段是可以选中的文字。'),
        ],
      ),
    },
  );
  await tester.pumpWidget(
    testApp(const Scaffold(body: ChatList(sessionId: 's1', topInset: 24, bottomInset: 0)), overrides: harness.overrides),
  );
  await pumpFrames(tester, 4);
}

void main() {
  setUpAll(loadTestFonts);

  testWidgets('a selected word keeps its selection while the handle drags the list', (tester) async {
    await _pumpChat(tester);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();

    final paragraph = tester.renderObject<RenderParagraph>(_paragraph());
    final word = paragraph.getBoxesForSelection(const TextSelection(baseOffset: 0, extentOffset: 6)).single;
    await tester.longPressAt(paragraph.localToGlobal(word.toRect().center));
    await tester.pumpAndSettle();
    expect(_selected(paragraph), isNotEmpty, reason: 'the long press selects a run of text');

    final region = tester.state<SelectableRegionState>(find.byType(SelectableRegion).first);
    final selectedFocus = FocusManager.instance.primaryFocus;
    final overlay = region.selectionOverlay;
    expect(overlay, isNotNull);

    // The list is long enough to scroll up towards the start of the reply.
    final position = _listPosition(tester);
    final before = position.pixels;
    expect(before, greaterThan(position.minScrollExtent + 100));

    // The end handle is dragged to the top edge of the list and held there.
    final handle = paragraph.getBoxesForSelection(paragraph.selections.single).single.toRect().bottomRight;
    final box = tester.renderObject(find.byType(ChatList)) as RenderBox;
    final drag = await tester.startGesture(paragraph.localToGlobal(handle + const Offset(1, 5)));
    await tester.pump();
    expect(overlay!.isDraggingEndHandle, isTrue, reason: 'the end handle is held');

    await drag.moveTo(box.localToGlobal(const Offset(200, 8)));
    for (var i = 0; i < 20; i++) {
      await tester.pump(const Duration(milliseconds: 16));
    }

    expect(position.pixels, lessThan(before - 30), reason: 'the list follows the handle to its edge');
    expect(_selected(paragraph), isNotEmpty, reason: 'the selection is still there');
    expect(FocusManager.instance.primaryFocus, same(selectedFocus), reason: 'the selection keeps its focus');
    expect(tester.takeException(), isNull);

    await drag.up();
    await tester.pumpAndSettle();
    // Releasing stops the scrolling: a still finger asks for no frame.
    final stopped = position.pixels;
    await tester.pump(const Duration(milliseconds: 200));
    expect(position.pixels, stopped);
  }, variant: TargetPlatformVariant.only(TargetPlatform.android));
}
