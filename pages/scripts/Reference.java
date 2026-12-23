import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

// Tooling only. Parse source without loading application classes or running processors.
class Reference extends TreeScanner<Void, Void> {
    String file;
    final Map<String,ExpressionTree> constants = new HashMap<>();
    final Set<String> resolving = new HashSet<>();

    void emit(String kind, Object... parts) {
        System.out.println(kind + "\t" + file + "\t" + Arrays.stream(parts)
                .map(x -> x.toString().replaceAll("\\s+", " ").trim()).collect(Collectors.joining("\t")));
    }

    String key(ExpressionTree e) {
        if (e instanceof LiteralTree l && l.getValue() instanceof String s) return s;
        if (e instanceof ParenthesizedTree p) return key(p.getExpression());
        if (e instanceof BinaryTree b && e.getKind() == Tree.Kind.PLUS) {
            String a = key(b.getLeftOperand()), c = key(b.getRightOperand());
            if (a != null && c != null) return a + c;
        }
        String id = e.toString();
        if (!constants.containsKey(id) || !resolving.add(id)) return null;
        try { return key(constants.get(id)); } finally { resolving.remove(id); }
    }

    @Override public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
        String method = call.getMethodSelect().toString();
        var args = call.getArguments();
        ExpressionTree path = null;
        if (method.endsWith("JSONPath.eval") && args.size() == 2 && args.get(0).toString().equals("config"))
            path = args.get(1);
        if (method.equals("getFeatYamlValue") && args.size() == 1) path = args.get(0);
        if (path != null) {
            String value = key(path);
            if (value != null && value.startsWith("$.")) emit("key",value.substring(2));
            else emit("dynamic",path);
        }
        return super.visitMethodInvocation(call,unused);
    }

    void parse(CompilationUnitTree unit, ClassTree type) {
        constants.clear();
        for (Tree member : type.getMembers()) {
            if (member instanceof VariableTree field) {
                var flags = field.getModifiers().getFlags();
                if (flags.contains(Modifier.STATIC) && flags.contains(Modifier.FINAL) && field.getInitializer()!=null)
                    constants.put(field.getName().toString(),field.getInitializer());
                if (file.endsWith("/ServerOptions.java") && !flags.contains(Modifier.STATIC))
                    emit("field",field.getName(),field.getType(),Objects.toString(field.getInitializer(),"未显式初始化"));
            }
            if (!(member instanceof MethodTree m) || m.getReturnType()==null) continue;
            var flags = m.getModifiers().getFlags();
            if (flags.contains(Modifier.PRIVATE) ||
                    (!flags.contains(Modifier.PUBLIC) && type.getKind()!=Tree.Kind.INTERFACE)) continue;
            String signature = m.toString();
            if (m.getBody()!=null) signature = signature.substring(0,signature.lastIndexOf(m.getBody().toString()));
            emit("method",type.getSimpleName(),m.getName(),signature.trim().replaceFirst(";$","")+";");
        }
        if (file.startsWith("feat-cloud-aot/")) scan(type,null);
    }

    public static void main(String[] args) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var errors = new DiagnosticCollector<JavaFileObject>();
        var files = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).lines().toList();
        try (var fm = compiler.getStandardFileManager(errors,null,StandardCharsets.UTF_8)) {
            var task = (JavacTask)compiler.getTask(null,fm,errors,List.of("-proc:none"),null,fm.getJavaFileObjectsFromStrings(files));
            var ref = new Reference();
            for (var unit : task.parse()) {
                ref.file = unit.getSourceFile().getName().replace('\\','/');
                for (var t : unit.getTypeDecls()) if (t instanceof ClassTree c) ref.parse(unit,c);
            }
        }
        for (var d : errors.getDiagnostics()) if (d.getKind()==Diagnostic.Kind.ERROR)
            throw new IllegalArgumentException(d.toString());
    }
}
