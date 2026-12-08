package com.tkisor.nekojs.probe.testfixture.samechild;

import com.tkisor.nekojs.probe.testfixture.samebase.Token;

public class CallbackUser {
    public Token invokeBase(
            com.tkisor.nekojs.probe.testfixture.samebase.Callback callback,
            Token value) { return callback.apply(value); }

    public Token invokeLocal(
            Callback callback, Token value) { return callback.apply(value); }
}
