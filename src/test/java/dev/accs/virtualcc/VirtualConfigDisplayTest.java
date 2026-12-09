package dev.accs.virtualcc;

public final class VirtualConfigDisplayTest {
    public static void run() {
        VirtualConfig c = new VirtualConfig();
        require(c.display(0,false).equals("\uE201\uE003\uE107\uE002"), "regular zero and icon spacing");
        require(c.display(1,false).startsWith("\uE201"), "one digit spacing");
        require(c.display(12,false).startsWith("\uE202"), "two digit spacing");
        require(c.display(123,false).startsWith("\uE203"), "three digit spacing");
        require(c.display(12_345,false).startsWith("\uE205"), "five-digit spacing");
        require(c.display(123_456,false).startsWith("\uE206"), "six-digit spacing");
        require(c.display(1000,false).equals("\uE204\uE004\uE200\uE003\uE003\uE003\uE107\uE002"), "comma glyph and four-digit spacing");
        require(c.display(9_999_999,false).startsWith("\uE207"), "seven-digit spacing");
        require(c.display(Long.MAX_VALUE,false).equals(c.display(9_999_999,false)), "visual cap preserves exact cap output");
        require(c.display(0,true).equals("\uE201\uE00D\uE107\uE208"), "underwater zero remap and icon");
        require(c.display(1000,true).contains("\uE209"), "underwater comma");
        require(c.display(-1,false).equals(c.display(0,false)), "nonnegative visual output");
        require(c.display(250,false,true).equals("\uE104\uE00E\uE108\uE10D\uE10F" + c.display(250,false)), "keep-inventory on glyph preserves currency position");
        require(c.display(250,true,false).equals("\uE104\uE00F\uE108\uE10D\uE10F" + c.display(250,true)), "keep-inventory off glyph preserves underwater currency");
    }
    private static void require(boolean value,String check) { if (!value) throw new AssertionError(check); }
}
