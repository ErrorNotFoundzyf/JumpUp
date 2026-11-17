import java.net.*;
import java.nio.file.*;
public class Download {
    public static void main(String[] args) throws Exception {
        for (int i=0; i<args.length; i+=2) {
            var out = Path.of(args[i+1]);
            Files.createDirectories(out.toAbsolutePath().getParent());
            var connection = URI.create(args[i]).toURL().openConnection();
            connection.setConnectTimeout(30000); connection.setReadTimeout(60000);
            try (var stream = connection.getInputStream()) {
                Files.copy(stream, out, StandardCopyOption.REPLACE_EXISTING);
            }
            System.out.println(out + " " + Files.size(out) + " bytes");
        }
    }
}
