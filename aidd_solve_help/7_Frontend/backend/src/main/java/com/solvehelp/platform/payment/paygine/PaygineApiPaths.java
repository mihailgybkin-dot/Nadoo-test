package com.solvehelp.platform.payment.paygine;

/**
 * Адреса Best2Pay «Кубышка» из схемы ИП Губкин МА / nadoo.ru.
 * База: {@code https://test.best2pay.net} (тест) или {@code https://pay.best2pay.net} (прод).
 * Перед любой финансовой операцией — {@link #REGISTER}.
 */
public final class PaygineApiPaths {

    private PaygineApiPaths() {}

    /** Регистрация заказа (обязательна до PayIn / Purchase / PayOut). */
    public static final String REGISTER = "/webapi/Register";

    /** Одностадийное пополнение Кубышки с карты. */
    public static final String SD_PAY_IN = "/webapi/b2puser/sd-services/SDPayIn";

    /** Пополнение Кубышки через СБП. */
    public static final String SD_PAY_IN_SBP = "/webapi/b2puser/sd-services/SDPayInSBP";

    /** Пополнение Кубышки СБП по QR. */
    public static final String SD_PAY_IN_SBP_QR = "/webapi/b2puser/sd-services/SDPayInSBPQRLink";

    /**
     * Тестовая имитация оплаты СБП (только test.best2pay.net).
     * Живёт в корне хоста, а не под {@code /webapi}: {@code /webapi/test/SBPTestCase} Apache отдаёт 403 всем
     * (проверено 07.09.2026). Параметры: sector, order_id, case_id, mode=1,
     * signature = sha256(sector + case_id + order_id + password).
     */
    public static final String SBP_TEST_CASE = "/test/SBPTestCase";

    /** Двухстадийное холдирование карты: Debit → Complete при актах. */
    public static final String SD_PAY_IN_DEBIT = "/webapi/b2puser/sd-services/SDPayInDebit";
    public static final String SD_PAY_IN_DEBIT2 = "/webapi/b2puser/sd-services/SDPayInDebit2";
    public static final String SD_COMPLETE = "/webapi/b2puser/sd-services/SDComplete";

    /**
     * Anna 23.11.2026 (sector 9778): рабочий Complete без b2puser —
     * {@code /webapi/sd/SDComplete?sector=&id=&signature=} (подпись sector+id+password).
     */
    public static final String SD_COMPLETE_CLASSIC = "/webapi/sd/SDComplete";

    /**
     * Списание с Кубышки на р/с ЮЛ (ИП Губкин / ЮЛ исполнителя).
     * Обязательны {@code acc_number} и FiscalData: Anna — только {@code fiscaldata}
     * (без {@code fiscal_positions}).
     */
    public static final String SD_PURCHASE = "/webapi/b2puser/sd-services/SDPurchase";

    /** Вывод с Кубышки на карту ФЛ. */
    public static final String SD_PAY_OUT = "/webapi/b2puser/sd-services/SDPayOut";

    /** Вывод на карту через платёжную страницу. */
    public static final String SD_PAY_OUT_PAGE = "/webapi/b2puser/sd-services/SDPayOutPage";

    /** Проверка СБП-вывода. */
    public static final String SD_PAY_OUT_SBP_PRECHECK = "/webapi/b2puser/sd-services/SDPayOutSBPPrecheck";

    /** Вывод на СБП. */
    public static final String SD_PAY_OUT_SBP = "/webapi/b2puser/sd-services/SDPayOutSBP";

    public static final String SD_REVERSE = "/webapi/b2puser/sd-services/SDReverse";
    public static final String SD_GET_BALANCE = "/webapi/b2puser/sd-services/SDGetBalance";
    public static final String ORDER = "/webapi/Order";

    /** Инфо об операции; с get_token=1 возвращает токен карты для SDPayOut / Purchase. */
    public static final String OPERATION = "/webapi/Operation";
    public static final String REVERSE = "/webapi/Reverse";

    /** Классическое списание по токену на уже зарегистрированный заказ (без платёжной формы). */
    public static final String PURCHASE = "/webapi/Purchase";

    /** Повторное списание по заказу привязки (recurrent_id), без платёжной формы. */
    public static final String RECURRING = "/webapi/Recurring";
}
