public final class ChartProfile {
    public static void main(String[] args) throws ReflectiveOperationException {
        if (args.length < 2) {
            throw new IllegalArgumentException("Usage: ChartProfile.java <fixture class> <method> [method...]");
        }
        Class<?> fixture = Class.forName(args[0]);
        for (int i = 1; i < args.length; i++) {
            Object instance = fixture.getConstructor().newInstance();
            fixture.getMethod(args[i]).invoke(instance);
        }
    }
}
