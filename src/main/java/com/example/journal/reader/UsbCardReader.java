package com.example.journal.reader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class UsbCardReader implements AutoCloseable {

    private final InputStream inputStream;
    private final Consumer<String> onCardRead;
    private final Consumer<Throwable> onError;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread listenerThread;

    public UsbCardReader(InputStream inputStream, Consumer<String> onCardRead) {
        this(inputStream, onCardRead, Throwable::printStackTrace);
    }

    public UsbCardReader(InputStream inputStream, Consumer<String> onCardRead, Consumer<Throwable> onError) {
        this.inputStream = Objects.requireNonNull(inputStream, "InputStream не может быть null");
        this.onCardRead = Objects.requireNonNull(onCardRead, "Обработчик считывания карты не может быть null");
        this.onError = Objects.requireNonNull(onError, "Обработчик ошибок не может быть null");
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        listenerThread = new Thread(this::readLoop, "usb-card-reader-thread");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }

    private void readLoop() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while (running.get() && (line = reader.readLine()) != null) {
                String cardId = line.trim();
                if (!cardId.isEmpty()) {
                    onCardRead.accept(cardId);
                }
            }
        } catch (IOException e) {
            if (running.get()) {
                onError.accept(e);
            }
        } finally {
            running.set(false);
        }
    }

    public void stop() {
        running.set(false);
        if (listenerThread != null) {
            listenerThread.interrupt();
        }
    }

    @Override
    public void close() {
        stop();
    }

    public boolean isRunning() {
        return running.get();
    }
}