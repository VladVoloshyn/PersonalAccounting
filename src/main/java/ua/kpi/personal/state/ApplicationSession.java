
package ua.kpi.personal.state;

import ua.kpi.personal.model.User;
import ua.kpi.personal.controller.MainController;

import ua.kpi.personal.repo.BudgetAccessDao;
import ua.kpi.personal.repo.SharedBudgetDao;
import ua.kpi.personal.repo.TemplateDao;
import ua.kpi.personal.repo.TransactionDao;
import ua.kpi.personal.repo.AccountDao;

import ua.kpi.personal.service.BudgetAccessService;
import ua.kpi.personal.service.TransactionService;
import ua.kpi.personal.service.AccountService;
import ua.kpi.personal.service.ExchangeRateService;
import ua.kpi.personal.service.TemplateSchedulerService;

import ua.kpi.personal.processor.TransactionProcessor;
import ua.kpi.personal.processor.JdbcTransactionProcessor;
import ua.kpi.personal.processor.BalanceCheckDecorator;
import ua.kpi.personal.processor.CurrencyDecorator;

import ua.kpi.personal.model.access.SharedBudget;

import javafx.stage.Stage;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.application.Platform;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

public class ApplicationSession {

    private static ApplicationSession instance;

    private SessionState currentState;
    private User currentUser;
    private Stage primaryStage;
    private MainController mainController;

    private Long currentBudgetId;
    private BudgetAccessState currentBudgetAccessState;

    private final TemplateDao templateDao = new TemplateDao();
    private final TransactionDao transactionDao = new TransactionDao();
    private final SharedBudgetDao sharedBudgetDao = new SharedBudgetDao();
    private final BudgetAccessDao budgetAccessDao = new BudgetAccessDao();
    private final AccountDao accountDao = new AccountDao();

    private TemplateSchedulerService schedulerService;

    private final BudgetAccessService budgetAccessService;
    private final TransactionService transactionService;
    private final AccountService accountService;

    // Конструктор сесії
    private ApplicationSession(Stage primaryStage) {

        this.primaryStage = primaryStage;
        this.currentState = new LoggedOutState();

        this.currentBudgetId = null;
        this.currentBudgetAccessState = new NoAccessState();

        this.budgetAccessService = new BudgetAccessService(
                budgetAccessDao,
                sharedBudgetDao,
                this
        );

        this.accountService = new AccountService(
                accountDao,
                this
        );

        TransactionProcessor baseProcessor =
                new JdbcTransactionProcessor(
                        transactionDao,
                        accountDao,
                        accountService
                );

        ExchangeRateService rateService =
                new ExchangeRateService();

        TransactionProcessor currencyProcessor =
                new CurrencyDecorator(
                        baseProcessor,
                        rateService
                );

        TransactionProcessor fullProcessor =
                new BalanceCheckDecorator(
                        currencyProcessor,
                        accountDao,
                        transactionDao
                );

        this.transactionService =
                new TransactionService(
                        transactionDao,
                        fullProcessor,
                        this
                );

        loadView();
    }

    // Ініціалізація сесії
    public static void initialize(Stage stage) {

        if (instance != null) {
            throw new IllegalStateException(
                    "ApplicationSession вже ініціалізовано."
            );
        }

        instance = new ApplicationSession(stage);
    }

    // Отримання поточної сесії
    public static ApplicationSession getInstance() {

        if (instance == null) {
            throw new IllegalStateException(
                    "ApplicationSession не ініціалізовано. " +
                            "Викличте initialize(Stage) у методі start()."
            );
        }

        return instance;
    }

    // Зміна стану застосунку
    public void changeState(SessionState newState) {

        if (newState == null) {
            throw new IllegalArgumentException(
                    "Новий стан сесії не може бути null."
            );
        }

        this.currentState = newState;
        loadView();
    }

    // Вхід користувача
    public void login(User user) {

        currentState.handleLogin(this, user);

        if (this.currentUser == null ||
                this.currentUser.getId() == null) {

            System.err.println(
                    "Помилка: користувач не авторизований " +
                            "або не має ID."
            );

            return;
        }

        Long userId = currentUser.getId();

        // Отримуємо всі бюджети, доступні користувачу
        List<SharedBudget> budgets =
                sharedBudgetDao.findBudgetsByUserId(userId);

        if (budgets != null && !budgets.isEmpty()) {

            SharedBudget selectedBudget = null;

            // Спочатку шукаємо персональний бюджет
            for (SharedBudget budget : budgets) {

                if (Objects.equals(
                        budget.getOwnerId(),
                        userId
                ) && "Мій персональний бюджет"
                        .equalsIgnoreCase(
                                budget.getName().trim()
                        )) {

                    selectedBudget = budget;
                    break;
                }
            }

            // Якщо персонального немає,
            // шукаємо будь-який власний бюджет
            if (selectedBudget == null) {

                for (SharedBudget budget : budgets) {

                    if (Objects.equals(
                            budget.getOwnerId(),
                            userId
                    )) {

                        selectedBudget = budget;
                        break;
                    }
                }
            }

            // Якщо власних немає,
            // вибираємо перший бюджет із доступних
            if (selectedBudget == null) {
                selectedBudget = budgets.get(0);
            }

            try {

                budgetAccessService.switchActiveBudget(
                        selectedBudget.getId()
                );

                System.out.println(
                        "Після входу вибрано бюджет: " +
                                selectedBudget.getName() +
                                " (ID: " +
                                selectedBudget.getId() +
                                ")"
                );

            } catch (SecurityException e) {

                currentBudgetId = null;
                currentBudgetAccessState =
                        new NoAccessState();

                System.err.println(
                        "Помилка доступу до бюджету: " +
                                e.getMessage()
                );
            }

        } else {

            currentBudgetId = null;
            currentBudgetAccessState =
                    new NoAccessState();

            System.err.println(
                    "Не знайдено доступних бюджетів " +
                            "для користувача ID: " +
                            userId
            );
        }

        // Запускаємо перевірку запланованих операцій
        initializeSchedulerAndRunChecks();
    }

    // Вихід із системи
    public void logout() {

        if (this.schedulerService != null) {

            this.schedulerService.stopScheduler();
            this.schedulerService = null;
        }

        this.currentUser = null;
        this.mainController = null;

        this.currentBudgetId = null;
        this.currentBudgetAccessState =
                new NoAccessState();

        currentState.handleLogout(this);
    }

    // Ініціалізація планувальника
    private void initializeSchedulerAndRunChecks() {

        if (currentUser == null ||
                currentUser.getId() == null) {
            return;
        }

        System.out.println(
                "Запуск ініціалізації планувальника " +
                        "для користувача ID: " +
                        currentUser.getId()
        );

        if (this.schedulerService != null) {
            this.schedulerService.stopScheduler();
        }

        this.schedulerService =
                new TemplateSchedulerService(
                        templateDao,
                        transactionService
                                .getTransactionProcessor()
                );

        schedulerService.runScheduledChecks(
                currentUser.getId()
        );
    }

    // Завантаження JavaFX-інтерфейсу
    private void loadView() {

        String fxmlPath = null;

        try {

            fxmlPath = currentState.getFxmlView();

            if ("/fxml/login.fxml".equals(fxmlPath)) {
                this.mainController = null;
            }

            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource(fxmlPath)
            );

            Scene scene = new Scene(loader.load());

            boolean isRootView =
                    "/fxml/root_view.fxml".equals(fxmlPath);

            if (isRootView) {

                primaryStage.setTitle(
                        "Персональний фінансовий облік"
                );

                primaryStage.setResizable(true);
                primaryStage.setMaximized(false);

                MainController newMainController =
                        loader.getController();

                if (newMainController != null) {

                    this.mainController =
                            newMainController;

                    newMainController.showInitialView();
                }

            } else if ("/fxml/login.fxml".equals(fxmlPath)) {

                primaryStage.setTitle(
                        "Вхід / Реєстрація"
                );

                primaryStage.setResizable(false);
                primaryStage.setMaximized(false);
            }

            primaryStage.setScene(scene);
            primaryStage.show();

            if (isRootView) {

                Platform.runLater(() -> {

                    if (primaryStage.getScene().getRoot()
                            instanceof javafx.scene.layout.BorderPane) {

                        primaryStage.setMaximized(true);

                        System.out.println(
                                "Stage: Вікно основної програми " +
                                        "успішно максимізовано."
                        );
                    }
                });
            }

        } catch (IOException e) {

            System.err.println(
                    "Помилка завантаження FXML: " +
                            fxmlPath
            );

            e.printStackTrace();
        }
    }

    // Поточний бюджет
    public Long getCurrentBudgetId() {
        return currentBudgetId;
    }

    public void setCurrentBudgetId(Long currentBudgetId) {
        this.currentBudgetId = currentBudgetId;
    }

    // Стан доступу до бюджету
    public BudgetAccessState getCurrentBudgetAccessState() {

        if (currentBudgetAccessState == null) {
            return new NoAccessState();
        }

        return currentBudgetAccessState;
    }

    public void setCurrentBudgetAccessState(
            BudgetAccessState currentBudgetAccessState) {

        this.currentBudgetAccessState =
                currentBudgetAccessState != null
                        ? currentBudgetAccessState
                        : new NoAccessState();

        if (this.mainController != null) {

            this.mainController.updateViewForNewBudget();
        }
    }

    // Головний контролер
    public MainController getMainController() {
        return this.mainController;
    }

    public void setMainController(
            MainController controller) {

        this.mainController = controller;
    }

    // Сервіси
    public BudgetAccessService getBudgetAccessService() {
        return budgetAccessService;
    }

    public TransactionService getTransactionService() {
        return transactionService;
    }

    public AccountService getAccountService() {
        return accountService;
    }

    // Користувач
    public User getCurrentUser() {
        return currentUser;
    }

    public void setCurrentUser(User currentUser) {
        this.currentUser = currentUser;
    }

    // Головне вікно
    public Stage getPrimaryStage() {
        return primaryStage;
    }

    // DAO
    public BudgetAccessDao getBudgetAccessDao() {
        return budgetAccessDao;
    }

    public SharedBudgetDao getSharedBudgetDao() {
        return sharedBudgetDao;
    }

    public AccountDao getAccountDao() {
        return accountDao;
    }

    public TransactionDao getTransactionDao() {
        return transactionDao;
    }
}
