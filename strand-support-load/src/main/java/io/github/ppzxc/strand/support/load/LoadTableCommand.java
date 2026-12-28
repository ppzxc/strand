package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Objects;

final class LoadTableCommand {

    private LoadTableCommand() {}

    static int run(final List<String> args, final PrintStream out, final PrintStream err) throws IOException {
        final int status;
        if (args.size() == 2 && Objects.equals(args.get(0), "--input")) {
            status = read(args.get(1), out, err);
        } else {
            err.println("사용법: table --input <matrix 또는 overload 결과 JSON>");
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

    private static int render(final String file, final PrintStream out, final PrintStream err) throws IOException {
        final JsonObject json =
                JsonParser.parseString(Files.readString(Paths.get(file))).getAsJsonObject();
        final String kind = json.has("kind") ? json.get("kind").getAsString() : "";
        final int status;
        if (json.has("status") && Objects.equals(json.get("status").getAsString(), "OK")) {
            status = renderKind(kind, json, out, err);
        } else {
            err.println("설정 오류: 측정 결과가 아닌 파일이다(--plan 출력 등). status=" + json.get("status"));
            status = 2;
        }
        return status;
    }

    private static int renderKind(
            final String kind, final JsonObject json, final PrintStream out, final PrintStream err) {
        int status = 0;
        if (Objects.equals(kind, "overload")) {
            out.print(VerdictReport.overload(json));
        } else if (json.has("cells")) {
            out.print(TableReport.markdown(json));
        } else {
            err.println("설정 오류: 표로 만들 수 있는 것은 matrix와 overload 결과뿐이다. kind=" + kind);
            status = 2;
        }
        return status;
    }
}
