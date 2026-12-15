package com.termux.terminal;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A terminal session coupled to a remote pane instead of a local process.
 * <p>
 * Heeler changes Termux's class here: output arrives through {@link #append(byte[], int)}
 * and keyboard input and size changes leave through a {@link Transport}. All calls happen
 * on the main thread.
 */
public final class TerminalSession extends TerminalOutput {

    /** Where keyboard input and grid size changes go. */
    public interface Transport {
        void write(byte[] data, int offset, int count);

        void resize(int columns, int rows);
    }

    public final String mHandle = UUID.randomUUID().toString();

    TerminalEmulator mEmulator;

    /** Buffer to write translate code points into utf8 before writing. */
    private final byte[] mUtf8InputBuffer = new byte[5];

    /** Callback which gets notified when a session finishes or changes title. */
    TerminalSessionClient mClient;

    /** Set by the application for user identification of session, not by terminal. */
    public String mSessionName;

    private final Transport mTransport;
    private final Integer mTranscriptRows;

    public TerminalSession(Integer transcriptRows, TerminalSessionClient client, Transport transport) {
        this.mTranscriptRows = transcriptRows;
        this.mClient = client;
        this.mTransport = transport;
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        if (mEmulator != null) mEmulator.updateTerminalSessionClient(client);
    }

    /** Resize or create the emulator, and report the grid to the remote side. */
    public void updateSize(int columns, int rows) {
        if (mEmulator == null) {
            mEmulator = new TerminalEmulator(this, columns, rows, mTranscriptRows, mClient);
        } else {
            mEmulator.resize(columns, rows);
        }
        mTransport.resize(columns, rows);
    }

    /** Feed output of the remote pane into the emulator. Before the first size it is dropped. */
    public void append(byte[] data, int length) {
        if (mEmulator == null) return;
        mEmulator.append(data, length);
        notifyScreenUpdate();
    }

    /** The terminal title as set through escape sequences or null if none set. */
    public String getTitle() {
        return (mEmulator == null) ? null : mEmulator.getTitle();
    }

    /** Write data to the remote pane. */
    @Override
    public void write(byte[] data, int offset, int count) {
        mTransport.write(data, offset, count);
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }
        String text = new String(Character.toChars(codePoint));
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
        int position = 0;
        if (prependEscape) mUtf8InputBuffer[position++] = 27;
        System.arraycopy(encoded, 0, mUtf8InputBuffer, position, encoded.length);
        write(mUtf8InputBuffer, 0, position + encoded.length);
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    /** Notify the {@link #mClient} that the screen has changed. */
    protected void notifyScreenUpdate() {
        mClient.onTextChanged(this);
    }

    /** Reset state for terminal emulator state. */
    public void reset() {
        mEmulator.reset();
        notifyScreenUpdate();
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        mClient.onTitleChanged(this);
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        mClient.onCopyTextToClipboard(this, text);
    }

    @Override
    public void onPasteTextFromClipboard() {
        mClient.onPasteTextFromClipboard(this);
    }

    @Override
    public void onBell() {
        mClient.onBell(this);
    }

    @Override
    public void onColorsChanged() {
        mClient.onColorsChanged(this);
    }
}
