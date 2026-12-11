package group.austale.deitylandprotection;

import com.hypixel.hytale.logger.HytaleLogger;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.Level;

/**
 * File helpers for the plugin's data files (claims, upkeep).
 *
 * <p>Those files are the only record of who owns what, so they are never
 * written in place: a crash or power cut part-way through an in-place write
 * leaves a truncated file, which then loads as "no claims".</p>
 */
final class SafeFiles {
    private static final DateTimeFormatter BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private SafeFiles() {
    }

    /**
     * Replaces {@code file} with {@code content} so that readers only ever see the old file or
     * the complete new one. The content goes to a sibling temp file, is forced to disk, and is
     * then renamed over the target.
     */
    static void writeAtomically(Path file, CharSequence content) throws IOException {
        Path target = file.toAbsolutePath();
        Path dir = target.getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        ByteBuffer bytes = ByteBuffer.wrap(content.toString().getBytes(StandardCharsets.UTF_8));
        try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(true);
        }
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Call when a data file exists but did not load in full. The next save would overwrite it with
     * whatever did load, so this keeps a timestamped copy first and logs what happened.
     *
     * @return false if no copy could be made, in which case the caller must not save over the file
     */
    static boolean preserveUnreadable(Path file, String problem, HytaleLogger logger) {
        String name = String.valueOf(file.getFileName());
        try {
            Path backup = SafeFiles.backupUnreadable(file);
            logger.at(Level.SEVERE).log("DeityLandProtection " + name + " " + problem + ". A copy was kept at " + backup);
            return true;
        }
        catch (IOException e) {
            ((HytaleLogger.Api)logger.at(Level.SEVERE).withCause(e)).log("DeityLandProtection " + name + " " + problem
                    + ", and it could not be backed up. It will not be saved over, so changes made this session are not kept."
                    + " Fix the file, then restart or reload the plugin data.");
            return false;
        }
    }

    /** Copies {@code file} to a timestamped sibling and returns the path of the copy. */
    static Path backupUnreadable(Path file) throws IOException {
        Path source = file.toAbsolutePath();
        Path backup = source.resolveSibling(source.getFileName() + ".unreadable-" + LocalDateTime.now().format(BACKUP_STAMP));
        Files.copy(source, backup, StandardCopyOption.REPLACE_EXISTING);
        return backup;
    }
}
