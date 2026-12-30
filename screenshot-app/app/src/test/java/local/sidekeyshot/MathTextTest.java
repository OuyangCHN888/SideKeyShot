package local.sidekeyshot;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 固定 MathText 对常见模型输出的可读结果，防止解析器改动后回退。 */
public class MathTextTest {
    @Test public void rendersOptionalRootIndex() {
        assertEquals("³√(8)", MathText.format("\\sqrt[3]{8}"));
        assertEquals("ⁿ⁺¹√(x)", MathText.format("\\sqrt[n+1]{x}"));
        assertEquals("√(1/2)", MathText.format("\\sqrt{\\frac{1}{2}}"));
        assertEquals("³√(1/2)", MathText.format("\\sqrt[3]{\\frac12}"));
    }

    @Test public void rendersBracedMixedAndShorthandFractions() {
        assertEquals("1/2", MathText.format("\\frac{1}{2}"));
        assertEquals("1/2", MathText.format("\\frac12"));
        assertEquals("1/2", MathText.format("\\frac{1}2"));
        assertEquals("(a+b)/c", MathText.format("\\frac{a+b}{c}"));
        assertEquals("(√(4))/2", MathText.format("\\frac{\\sqrt{4}}{2}"));
    }

    @Test public void rendersBinomialCoefficient() {
        assertEquals("C(n, k)", MathText.format("\\binom{n}{k}"));
        assertEquals("C(n, k)", MathText.format("\\dbinom{n}{k}"));
    }

    @Test public void keepsOverlineVectorAndHatMeaning() {
        assertEquals("A\u0304B\u0304", MathText.format("\\overline{AB}"));
        assertEquals("AB→", MathText.format("\\vec{AB}"));
        assertEquals("x\u02C6", MathText.format("\\hat{x}"));
        assertEquals("x\u02DC", MathText.format("\\tilde{x}"));
        assertEquals("x\u02D9", MathText.format("\\dot{x}"));
    }

    @Test public void rendersCasesWithoutDuplicateComma() {
        String input = "\\begin{cases} x, & x>0 \\\\ -x, & x<0 \\end{cases}";
        assertEquals("{x, x>0; -x, x<0}", MathText.format(input));
    }

    @Test public void rendersCommonSetAndLogicCommands() {
        assertEquals("A ＼ B = ∅", MathText.format("A \\setminus B = \\varnothing"));
        assertEquals("x ∈ A ∧ x ∉ B", MathText.format("x \\in A \\land x \\notin B"));
        assertEquals("p ⇒ q ⇔ r", MathText.format("p \\implies q \\iff r"));
        assertEquals("x ∈ N", MathText.format("x \\in \\mathbb{N}"));
        assertEquals("x ∈ N", MathText.format("x \\in \\mathbb N"));
        assertEquals("a ≤ b ≥ c", MathText.format("a \\leqslant b \\geqslant c"));
    }

    @Test public void preservesUnknownCommandName() {
        assertEquals("\\foo bar", MathText.format("\\foo{bar}"));
        assertEquals("\\unknown x+y", MathText.format("\\unknown{x+y}"));
    }

    @Test public void keepsExistingMathRendering() {
        assertEquals("x²+x₁", MathText.format("x^{2}+x_{1}"));
        assertEquals("{ x | x>0 }", MathText.format("\\left\\{ x \\mid x>0 \\right\\}"));
        assertEquals("90°", MathText.format("90^\\circ"));
        assertEquals("1/2", MathText.format("\\boxed{\\frac{1}{2}}"));
        assertEquals("1/2", MathText.format("\\text{\\frac{1}{2}}"));
        assertEquals("1/2 |ₓ₌₀", MathText.format("\\left. \\frac{1}{2} \\right|_{x=0}"));
    }
}
