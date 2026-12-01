package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LoadTableCommand {

    private LoadTableCommand() {}

    static int run(final List<String> args, final PrintStream out, final PrintStream err) throws IOException {
        final int status;
        if (args.size() == 2 && Objects.equals(args.get(0), "--input")) {
            status = read(args.get(1), out, err);
        } else {
            err.println("사용법: table --input <matrix.json>");
            status = 2;
        }
        return status;
    }

    private static int read(final String file, final PrintStream out, final PrintStream err) throws IOException {
        final int status;
        if (Files.isRegularFile(Paths.get(file))) {
            status = render(file, out, err);
        } else {
            err.println("설정 오류: 입력 파일이 없다: " + file);
            status = 2;
        }
        return status;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The parsed document must be initialized after reading the validated input path; status is initialized beside the successful-output branch.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int render(final String file, final PrintStream out, final PrintStream err) throws IOException {
        final JsonObject json =
                JsonParser.parseString(Files.readString(Paths.get(file))).getAsJsonObject();
        int status = 0;
        if (json.has("status") && Objects.equals(json.get("status").getAsString(), "OK")) {
            out.print(TableReport.markdown(json));
        } else {
            err.println("설정 오류: 측정 결과가 아닌 파일이다(--plan 출력 등). status=" + json.get("status"));
            status = 2;
        }
        return status;
    }
}
