
package ua.kpi.personal.service;

import ua.kpi.personal.model.Account;
import ua.kpi.personal.model.Category;
import ua.kpi.personal.model.Goal;
import ua.kpi.personal.model.Transaction;

import ua.kpi.personal.repo.AccountDao;
import ua.kpi.personal.repo.CategoryCache;
import ua.kpi.personal.repo.GoalDao;
import ua.kpi.personal.repo.TransactionDao;

import ua.kpi.personal.model.analytics.MonthlyBalanceRow;
import ua.kpi.personal.model.analytics.ReportParams;
import ua.kpi.personal.model.analytics.CategoryReportRow;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

public class ReportingService {

    private final AccountDao accountDao;
    private final GoalDao goalDao;
    private final TransactionDao transactionDao;

    private static final String BASE_CURRENCY = "UAH";
    private static final double USD_RATE = 38.0;
    private static final double EUR_RATE = 41.5;

    public ReportingService(
            AccountDao accountDao,
            GoalDao goalDao,
            TransactionDao transactionDao) {

        this.accountDao = accountDao;
        this.goalDao = goalDao;
        this.transactionDao = transactionDao;
    }

    private static class MonthlyDynamicsAggregator {

        final String monthYear;
        double totalIncome = 0.0;
        double totalExpense = 0.0;

        public MonthlyDynamicsAggregator(String monthYear) {
            this.monthYear = monthYear;
        }

        public void addIncome(double amount) {
            this.totalIncome += amount;
        }

        public void addExpense(double amount) {
            this.totalExpense += amount;
        }
    }

    private double convertToBase(double amount, String currency) {

        if (currency == null || currency.trim().isEmpty()) {
            return 0.0;
        }

        if (BASE_CURRENCY.equalsIgnoreCase(currency)) {
            return amount;
        }

        switch (currency.toUpperCase()) {
            case "USD":
                return amount * USD_RATE;

            case "EUR":
                return amount * EUR_RATE;

            default:
                return 0.0;
        }
    }

    // Визначення внутрішнього внеску до фінансової цілі
    private boolean isGoalContribution(Transaction transaction) {

        if (transaction == null) {
            return false;
        }

        String description = transaction.getDescription();

        return description != null
                && description.trim().startsWith("Внесок у ціль:");
    }

    // Отримання транзакцій за вибраний період
    public List<Transaction> findTransactionsByDateRange(
            Long budgetId,
            LocalDate startDate,
            LocalDate endDate) {

        if (budgetId == null) {
            return List.of();
        }

        ReportParams params = new ReportParams(
                startDate,
                endDate,
                Collections.emptyList(),
                Collections.emptyList(),
                null
        );

        return transactionDao.findTransactionsByDateRange(
                params,
                budgetId
        );
    }

    // Загальний капітал: рахунки + фінансові цілі
    public double getTotalNetWorth(Long budgetId) {

        if (budgetId == null) {
            return 0.0;
        }

        List<Account> accounts =
                accountDao.findByBudgetId(budgetId);

        List<Goal> goals =
                goalDao.findByBudgetId(budgetId);

        double total = 0.0;

        for (Account acc : accounts) {
            total += convertToBase(
                    acc.getBalance(),
                    acc.getCurrency()
            );
        }

        for (Goal goal : goals) {

            double savedAmount =
                    goal.getCurrentAmount() == null
                            ? 0.0
                            : goal.getCurrentAmount();

            total += convertToBase(
                    savedAmount,
                    goal.getCurrency()
            );
        }

        return total;
    }

    // Доходи та реальні витрати за поточний місяць
    public Map<String, Double> getMonthlySummary(Long budgetId) {

        if (budgetId == null) {
            return Map.of(
                    "Income", 0.0,
                    "Expense", 0.0
            );
        }

        LocalDate today = LocalDate.now();

        LocalDate startDate =
                today.withDayOfMonth(1);

        LocalDate endDate =
                today.withDayOfMonth(today.lengthOfMonth());

        List<Transaction> transactions =
                findTransactionsByDateRange(
                        budgetId,
                        startDate,
                        endDate
                );

        double totalIncome = transactions.stream()
                .filter(t ->
                        "INCOME".equalsIgnoreCase(t.getType())
                )
                .mapToDouble(t ->
                        convertToBase(
                                t.getAmount(),
                                t.getCurrency()
                        )
                )
                .sum();

        double totalExpense = transactions.stream()
                .filter(t ->
                        "EXPENSE".equalsIgnoreCase(t.getType())
                )
                .filter(t -> !isGoalContribution(t))
                .mapToDouble(t ->
                        convertToBase(
                                t.getAmount(),
                                t.getCurrency()
                        )
                )
                .sum();

        return Map.of(
                "Income", totalIncome,
                "Expense", totalExpense
        );
    }

    // Витрати за категоріями без внутрішніх внесків
    public Map<String, Double> getExpensesByCategory(Long budgetId) {

        if (budgetId == null) {
            return Map.of();
        }

        List<Transaction> transactions =
                transactionDao.findByBudgetId(budgetId);

        return transactions.stream()
                .filter(t ->
                        "EXPENSE".equalsIgnoreCase(t.getType())
                                && t.getCategory() != null
                )
                .filter(t -> !isGoalContribution(t))
                .collect(Collectors.groupingBy(
                        t -> t.getCategory().getName(),
                        Collectors.summingDouble(t ->
                                convertToBase(
                                        t.getAmount(),
                                        t.getCurrency()
                                )
                        )
                ));
    }

    // Динаміка доходів та витрат за місяцями

    public List<MonthlyBalanceRow> getMonthlyDynamics(
            ReportParams params,
            Long budgetId) {

        System.out.println("=== НОВИЙ РОЗРАХУНОК МІСЯЧНОЇ ДИНАМІКИ ===");

        if (budgetId == null) {
            System.out.println("Помилка: бюджет не визначено.");
            return List.of();
        }

        List<Transaction> transactions =
                transactionDao.findTransactionsByDateRange(
                        params,
                        budgetId
                );

        Map<String, MonthlyDynamicsAggregator> summaryMap =
                new TreeMap<>();

        for (Transaction transaction : transactions) {

            System.out.println(
                    "Дата: " + transaction.getTransDate()
                            + " | Тип: " + transaction.getType()
                            + " | Сума: " + transaction.getAmount()
                            + " | Опис: " + transaction.getDescription()
                            + " | Внесок у ціль: " + isGoalContribution(transaction)
            );

            if (transaction.getTransDate() == null) {
                System.out.println("Пропущено транзакцію без дати.");
                continue;
            }

            String monthYear = java.time.YearMonth
                    .from(transaction.getTransDate())
                    .toString();

            String type = transaction.getType();

            double amount = convertToBase(
                    transaction.getAmount(),
                    transaction.getCurrency()
            );

            if ("EXPENSE".equalsIgnoreCase(type)
                    && isGoalContribution(transaction)) {

                System.out.println(
                        "Виключено внесок у ціль: "
                                + transaction.getAmount()
                                + " " + transaction.getCurrency()
                );

                continue;
            }

            MonthlyDynamicsAggregator aggregator =
                    summaryMap.computeIfAbsent(
                            monthYear,
                            MonthlyDynamicsAggregator::new
                    );

            if ("INCOME".equalsIgnoreCase(type)) {

                aggregator.addIncome(amount);

            } else if ("EXPENSE".equalsIgnoreCase(type)) {

                aggregator.addExpense(amount);
            }
        }

        List<MonthlyBalanceRow> result =
                summaryMap.values().stream()
                        .map(agg -> new MonthlyBalanceRow(
                                agg.monthYear,
                                agg.totalIncome,
                                agg.totalExpense
                        ))
                        .collect(Collectors.toList());

        System.out.println("=== ПІДСУМОК ЗВІТУ ===");

        for (MonthlyBalanceRow row : result) {
            System.out.println(
                    row.monthYear()
                            + " | Доходи: " + row.totalIncome()
                            + " | Витрати: " + row.totalExpense()
            );
        }

        return result;
    }


    // Підсумки за категоріями для звітів
    public List<CategoryReportRow> getCategorySummary(
            ReportParams params,
            Long budgetId) {

        List<Object[]> rawData =
                transactionDao.aggregateByCategorySummary(
                        params,
                        budgetId
                );

        Map<Long, Double> categoryTotals =
                new TreeMap<>();

        for (Object[] row : rawData) {

            Long categoryId = (Long) row[0];
            String type = (String) row[1];
            double amount = (Double) row[2];
            String currency = (String) row[3];

            double convertedAmount =
                    convertToBase(amount, currency);

            if ("EXPENSE".equalsIgnoreCase(type)) {
                convertedAmount = -convertedAmount;
            }

            categoryTotals.merge(
                    categoryId,
                    convertedAmount,
                    Double::sum
            );
        }

        return categoryTotals.entrySet().stream()
                .map(entry -> {

                    Long categoryId = entry.getKey();
                    double totalAmount = entry.getValue();

                    Category category =
                            CategoryCache.getById(categoryId);

                    String categoryName =
                            category != null
                                    ? category.getName()
                                    : "Без категорії (ID: "
                                    + categoryId + ")";

                    return new CategoryReportRow(
                            categoryName,
                            totalAmount
                    );
                })
                .filter(row ->
                        Math.abs(row.totalAmount()) > 0.001
                )
                .collect(Collectors.toList());
    }
}
