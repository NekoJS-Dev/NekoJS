package com.tkisor.nekojs.core.compiler;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.core.compiler.python.PythonToJsCompiler;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonFunctionReturnTest {
    @Test
    void functionsProduceNoneOnBareAndImplicitReturns() throws Exception {
        String code = compile("""
                def implicit():
                    pass
                def explicit():
                    return
                class C:
                    def value(self):
                        pass
                """);
        assertEquals(3, code.split("return null;", -1).length - 1, code);
    }

    @Test
    void constructorMayReturnNoneWithoutReturningAJsPrimitive() throws Exception {
        String source = """
                class Base:
                    pass
                class Derived(Base):
                    def __init__(self):
                        super().__init__()
                        def inner():
                            return
                        return None
                result = Derived().constructor is Derived
                """;
        String code = compile(source);
        CompilerSemanticsTest.python(source, "true");
        assertTrue(code.contains("return;"), code);
        assertEquals(1, code.split("return null;", -1).length - 1, code);
    }

    private static String compile(String source) throws Exception {
        return PythonToJsCompiler.compile(Path.of("returns.py"), source, CompileOptions.DEFAULT).code();
    }
}
